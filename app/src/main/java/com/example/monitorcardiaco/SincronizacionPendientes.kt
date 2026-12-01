package com.example.monitorcardiaco

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal object SincronizacionPendientes {
    private val mutex = Mutex()
    private const val CAMPO_CUENTA = "cuenta"

    fun programar(contexto: Context, cuenta: Long) {
        val datos = Data.Builder().putLong(CAMPO_CUENTA, cuenta).build()
        val condiciones = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED).build()
        val solicitud = PeriodicWorkRequestBuilder<TrabajoPendientes>(15, TimeUnit.MINUTES)
            .setInputData(datos).setConstraints(condiciones)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
        WorkManager.getInstance(contexto).enqueueUniquePeriodicWork(
            "cardio-pendientes-$cuenta", ExistingPeriodicWorkPolicy.KEEP, solicitud
        )
    }

    fun programarAhora(contexto: Context, cuenta: Long) {
        val datos = Data.Builder().putLong(CAMPO_CUENTA, cuenta).build()
        val solicitud = OneTimeWorkRequestBuilder<TrabajoPendientes>()
            .setInputData(datos)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(contexto).enqueueUniqueWork(
            "cardio-pendientes-inmediato-$cuenta", ExistingWorkPolicy.KEEP, solicitud
        )
    }

    suspend fun encolar(
        contexto: Context, cuenta: Long, tipo: String, contenido: JSONObject
    ): Int {
        val uid = CompartirDatos(contexto).usuarioActualSiConfigurado()
        val cola = ColaPendientes(contexto, cuenta)
        withContext(Dispatchers.IO) { cola.agregar(uid, tipo, contenido) }
        programar(contexto, cuenta)
        programarAhora(contexto, cuenta)
        return withContext(Dispatchers.IO) { cola.cantidad() }
    }

    suspend fun alIniciarFirebase(contexto: Context, cuenta: Long, uid: String) {
        withContext(Dispatchers.IO) { ColaPendientes(contexto, cuenta).asociarSinUid(uid) }
        programar(contexto, cuenta)
        programarAhora(contexto, cuenta)
    }

    // Devuelve false si queda trabajo sin confirmar. Nunca borra eventos
    // salvo que el servidor confirme que el documento ya existe o fue escrito.
    suspend fun enviar(contexto: Context, cuenta: Long): Boolean = mutex.withLock {
        val compartir = CompartirDatos(contexto)
        val uid = compartir.usuarioActualSiConfigurado() ?: return@withLock false
        val clave = compartir.clavePropia(cuenta) ?: return@withLock false
        val cola = ColaPendientes(contexto, cuenta)
        repeat(50) {
            val pendiente = withContext(Dispatchers.IO) { cola.primero() }
                ?: return@withLock true
            if (pendiente.uid != uid) return@withLock false
            try {
                val confirmado = withTimeoutOrNull(12_000L) {
                    compartir.publicar(
                        uid, clave, pendiente.tipo, JSONObject(pendiente.contenido), pendiente.id
                    )
                    true
                } == true
                if (!confirmado) return@withLock false
                withContext(Dispatchers.IO) { cola.quitar(pendiente.id) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                return@withLock false
            }
        }
        withContext(Dispatchers.IO) { cola.primero() == null }
    }

    fun cantidad(contexto: Context, cuenta: Long): Int =
        ColaPendientes(contexto, cuenta).cantidad()
}

internal class TrabajoPendientes(
    contexto: Context,
    parametros: WorkerParameters
) : CoroutineWorker(contexto, parametros) {
    override suspend fun doWork(): Result {
        val cuenta = inputData.getLong("cuenta", -1L)
        if (cuenta <= 0L) return Result.failure()
        return try {
            FirebaseLocal.configurar()
            val compartir = CompartirDatos(applicationContext)
            if (compartir.usuarioActualSiConfigurado() == null ||
                compartir.clavePropia(cuenta) == null) {
                // Sin sesión/clave: preservar datos y esperar nueva autenticación.
                return Result.success()
            }
            if (SincronizacionPendientes.enviar(applicationContext, cuenta)) {
                Result.success()
            } else Result.retry()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
