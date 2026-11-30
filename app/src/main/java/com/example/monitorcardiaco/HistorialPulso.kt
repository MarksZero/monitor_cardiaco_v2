package com.example.monitorcardiaco

import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException

internal enum class EstadoPulso(val descripcion: String) {
    EN_RANGO("Dentro de los umbrales"),
    BAJO("Bajo el umbral"),
    ALTO("Sobre el umbral")
}

internal fun estadoPulso(datos: JSONObject, bpm: Int): EstadoPulso? {
    val bajo = datos.optInt("low", -1)
    val alto = datos.optInt("high", -1)
    if (bajo <= 0 || alto <= bajo) return null
    return when {
        bpm < bajo -> EstadoPulso.BAJO
        bpm > alto -> EstadoPulso.ALTO
        else -> EstadoPulso.EN_RANGO
    }
}

internal data class MedicionPulso(val fecha: Long, val bpm: Int, val estado: EstadoPulso?)

internal data class ResumenHistorialPulso(
    val mediciones: List<MedicionPulso>,
    val ilegibles: Int
)

internal class HistorialPulso(private val directorio: File) {
    private fun archivo(numero: Long) = AtomicFile(File(directorio, "bpm-$numero.cifrado"))

    private fun lineas(archivo: AtomicFile): List<String> =
        try {
            archivo.openRead().bufferedReader().use { it.readLines() }
        } catch (error: FileNotFoundException) {
            if (archivo.baseFile.exists()) throw error
            emptyList()
        }

    @Synchronized
    fun guardar(numero: Long, medicion: MedicionPulso) {
        val archivo = archivo(numero)
        val anteriores = lineas(archivo).takeLast(999)
        val datos = "${medicion.fecha},${medicion.bpm},${medicion.estado?.name.orEmpty()}"
        val cifrado = Seguridad.cifrar(datos, numero)
        val contenido = (anteriores + cifrado).joinToString("\n", postfix = "\n")
        val salida = archivo.startWrite()
        try {
            salida.write(contenido.toByteArray(Charsets.UTF_8))
            archivo.finishWrite(salida)
        } catch (error: Exception) {
            archivo.failWrite(salida)
            throw error
        }
    }

    @Synchronized
    fun leer(numero: Long): ResumenHistorialPulso {
        val cifradas = lineas(archivo(numero)).filter { it.isNotBlank() }
        val mediciones = cifradas.mapNotNull { linea ->
            try {
                // El formato anterior contiene solo fecha y BPM.
                val campos = Seguridad.descifrar(linea, numero).split(',', limit = 3)
                val fecha = campos.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
                val bpm = campos.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
                if (fecha <= 0 || bpm <= 0) return@mapNotNull null
                val estado = EstadoPulso.entries.firstOrNull { it.name == campos.getOrNull(2) }
                MedicionPulso(fecha, bpm, estado)
            } catch (_: Exception) {
                null
            }
        }.sortedByDescending(MedicionPulso::fecha)
        return ResumenHistorialPulso(mediciones, cifradas.size - mediciones.size)
    }
}
