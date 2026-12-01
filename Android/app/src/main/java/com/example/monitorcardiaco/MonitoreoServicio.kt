package com.example.monitorcardiaco

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

// La pantalla y el servicio NO deben abrir simultáneamente el puerto HC-05.
internal object EstadoMonitoreo {
    @Volatile var pantallaVisible = false
}

internal class MonitoreoServicio : Service() {
    companion object {
        private const val CANAL = "cardio_monitoreo"
        private const val CANAL_AVISOS = "cardio_desconexion"
        private const val NOTIFICACION = 302
        private const val AVISO = 303
        private const val PREFERENCIAS = "monitoreo_activo"
        private const val CUENTA = "cuenta"

        fun iniciar(contexto: Context, numero: Long) {
            contexto.getSharedPreferences(PREFERENCIAS, Context.MODE_PRIVATE)
                .edit().putLong(CUENTA, numero).apply()
            val intento = Intent(contexto, MonitoreoServicio::class.java)
                .putExtra(CUENTA, numero)
            try {
                if (Build.VERSION.SDK_INT >= 26) contexto.startForegroundService(intento)
                else contexto.startService(intento)
            } catch (error: Exception) {
                contexto.getSharedPreferences(PREFERENCIAS, Context.MODE_PRIVATE)
                    .edit().remove(CUENTA).apply()
                throw error
            }
        }

        fun detener(contexto: Context) {
            contexto.getSharedPreferences(PREFERENCIAS, Context.MODE_PRIVATE)
                .edit().remove(CUENTA).apply()
            contexto.stopService(Intent(contexto, MonitoreoServicio::class.java))
        }

        fun cuentaActiva(contexto: Context): Long =
            contexto.getSharedPreferences(PREFERENCIAS, Context.MODE_PRIVATE)
                .getLong(CUENTA, -1L)
    }

    private val trabajo = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var ciclo: Job? = null
    private var bluetooth: ConexionBluetooth? = null
    private var base: BaseDatos? = null
    private var anteriorConectado = false
    private var avisoDesconexionEnviado = false
    private var comienzoSinConexion = SystemClock.elapsedRealtime()
    private var ultimaMedicion = 0L
    private var ultimoCompartido = 0L
    private var ultimoReintentoCola = 0L
    private lateinit var avisos: NotificationManager

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        avisos = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            avisos.createNotificationChannel(NotificationChannel(
                CANAL, "Monitoreo cardíaco", NotificationManager.IMPORTANCE_LOW
            ))
            avisos.createNotificationChannel(NotificationChannel(
                CANAL_AVISOS, "Pérdida de conexión del sensor", NotificationManager.IMPORTANCE_HIGH
            ))
        }
        FirebaseLocal.configurar()
    }

    private fun notificacion(texto: String, canal: String = CANAL): Notification {
        val abrir = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val constructor = if (Build.VERSION.SDK_INT >= 26)
            Notification.Builder(this, canal) else Notification.Builder(this)
        return constructor
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("CardioMonitor")
            .setContentText(texto)
            .setContentIntent(abrir)
            .setOngoing(canal == CANAL)
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val numero = intent?.getLongExtra(CUENTA, -1L)
            ?.takeIf { it > 0 } ?: cuentaActiva(this)
        if (numero <= 0) {
            stopSelf()
            return START_NOT_STICKY
        }
        val aviso = notificacion("Monitoreo activo. Esperando datos del sensor.")
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICACION, aviso,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else startForeground(NOTIFICACION, aviso)

        ciclo?.cancel()
        bluetooth?.cerrar()
        base?.close()
        base = BaseDatos(this)
        bluetooth = ConexionBluetooth(this)
        anteriorConectado = false
        avisoDesconexionEnviado = false
        comienzoSinConexion = SystemClock.elapsedRealtime()
        ciclo = trabajo.launch {
            while (isActive) {
                if (!EstadoMonitoreo.pantallaVisible) {
                    try {
                        val usuario = checkNotNull(base).comprobarUsuario(numero)
                        val equipo = checkNotNull(base).leerEquipo(numero)
                        val respuesta = withContext(Dispatchers.IO) {
                            if (macBluetoothValida(equipo.ip)) {
                                checkNotNull(bluetooth).peticion(equipo, "/status", null)
                            } else Conexion(equipo).peticion("/status")
                        }
                        check(respuesta.getString("role") == rolDelEquipo(usuario.rol)) {
                            "El rol del ESP no coincide con la cuenta."
                        }
                        val activo = respuesta.getBoolean("signal")
                        val bpm = respuesta.getInt("bpm")
                        if (!anteriorConectado) {
                            avisos.cancel(AVISO)
                            avisos.notify(NOTIFICACION, notificacion("ESP conectado. Monitoreo activo."))
                        }
                        anteriorConectado = true
                        avisoDesconexionEnviado = false
                        comienzoSinConexion = SystemClock.elapsedRealtime()
                        if (usuario.rol == "usuario" && activo && bpm > 0) {
                            val ahora = SystemClock.elapsedRealtime()
                            if (ahora - ultimaMedicion >= 10000L) {
                                try {
                                    HistorialPulso(filesDir).guardar(numero,
                                        MedicionPulso(System.currentTimeMillis(), bpm,
                                            estadoPulso(respuesta, bpm)))
                                    ultimaMedicion = ahora
                                } catch (_: Exception) {
                                    avisos.notify(NOTIFICACION,
                                        notificacion("Sensor activo; error al guardar historial."))
                                }
                            }
                            if (ahora - ultimoCompartido >= 10000L) {
                                try {
                                    SincronizacionPendientes.encolar(this@MonitoreoServicio, numero,
                                        "medicion", JSONObject().put("bpm", bpm).put("signal", true))
                                    ultimoCompartido = ahora
                                } catch (_: Exception) {
                                    avisos.notify(NOTIFICACION,
                                        notificacion("Sensor activo; error al guardar pendientes."))
                                }
                            }
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        checkNotNull(bluetooth).cerrar()
                        val tiempoSinConexion = SystemClock.elapsedRealtime() - comienzoSinConexion
                        if (!avisoDesconexionEnviado &&
                            (anteriorConectado || tiempoSinConexion >= 15000L)) {
                            avisos.notify(NOTIFICACION,
                                notificacion("ESP desconectado. Reconectando..."))
                            avisos.notify(AVISO, notificacion(
                                "Se perdió Wi-Fi o Bluetooth con el sensor.", CANAL_AVISOS))
                            avisoDesconexionEnviado = true
                        }
                        anteriorConectado = false
                    }
                }
                // Sin bloquear las consultas de BPM: WorkManager realiza la sincronización.
                val ahora = SystemClock.elapsedRealtime()
                if (ahora - ultimoReintentoCola >= 30000L) {
                    ultimoReintentoCola = ahora
                    SincronizacionPendientes.programarAhora(this@MonitoreoServicio, numero)
                }
                delay(2000L)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        ciclo?.cancel()
        trabajo.cancel()
        bluetooth?.cerrar()
        base?.close()
        super.onDestroy()
    }
}
