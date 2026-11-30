package com.example.monitorcardiaco

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.IOException
import java.util.Locale
import java.util.UUID

private val MAC_BLUETOOTH = Regex("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}")
private val UUID_SPP = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")

fun macBluetoothValida(direccion: String) = MAC_BLUETOOTH.matches(direccion)

internal class ConexionBluetooth(private val contexto: Context) {
    private class Enlace(val direccion: String, val socket: BluetoothSocket) {
        val entrada by lazy { BufferedInputStream(socket.inputStream) }
    }

    private val reloj = Handler(Looper.getMainLooper())
    private val bloqueoPeticiones = Any()
    private val bloqueoEnlace = Any()
    private var enlace: Enlace? = null

    fun cerrar() {
        val anterior = synchronized(bloqueoEnlace) { enlace.also { enlace = null } }
        runCatching { anterior?.socket?.close() }
    }

    @SuppressLint("MissingPermission")
    fun peticion(sesion: Sesion, ruta: String, cuerpo: JSONObject?): JSONObject = synchronized(bloqueoPeticiones) {
        val direccion = sesion.ip.uppercase(Locale.ROOT)
        val adaptador = contexto.getSystemService(BluetoothManager::class.java)?.adapter
            ?: throw IOException("Este teléfono no tiene Bluetooth.")
        if (!adaptador.isEnabled) throw IOException("Activa Bluetooth en el teléfono.")
        val dispositivo = adaptador.bondedDevices.firstOrNull { it.address == direccion }
            ?: throw IOException("Empareja el HC-05 desde Ajustes de Android.")

        val actual = synchronized(bloqueoEnlace) {
            enlace?.takeIf { it.direccion == direccion } ?: run {
                runCatching { enlace?.socket?.close() }
                Enlace(direccion, dispositivo.createRfcommSocketToServiceRecord(UUID_SPP)).also { enlace = it }
            }
        }
        val expiracion = Runnable { runCatching { actual.socket.close() } }
        reloj.postDelayed(expiracion, 5500)
        val respuesta = try {
            if (!actual.socket.isConnected) actual.socket.connect()
            val solicitud = JSONObject().put("path", ruta).put("user", sesion.usuario).put("token", sesion.clave)
            if (cuerpo != null) solicitud.put("body", cuerpo)
            actual.socket.outputStream.apply {
                write((solicitud.toString() + "\n").toByteArray(Charsets.UTF_8))
                flush()
            }
            val linea = java.io.ByteArrayOutputStream()
            while (true) {
                val octeto = actual.entrada.read()
                if (octeto < 0) throw IOException("El HC-05 cerró la conexión.")
                if (octeto == 10) break
                if (linea.size() >= 1024) throw IOException("Respuesta Bluetooth demasiado larga.")
                linea.write(octeto)
            }
            JSONObject(linea.toString("UTF-8"))
        } catch (e: Exception) {
            synchronized(bloqueoEnlace) { if (enlace === actual) enlace = null }
            runCatching { actual.socket.close() }
            throw e
        } finally {
            reloj.removeCallbacks(expiracion)
        }
        val datos = respuesta.getJSONObject("body")
        when (respuesta.getInt("code")) {
            200 -> datos
            401 -> throw IOException("Revisa el usuario y el token del ESP.")
            403 -> throw IOException("La cuenta del ESP no tiene permiso.")
            else -> throw IOException(datos.optString("error", "El ESP rechazó la solicitud."))
        }
    }
}
