package com.example.monitorcardiaco

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

// Cada evento tiene un ID estable. Se almacena CIFRADO con Android Keystore.
// Esto evita perder alertas si Android se cierra antes de recuperar la red.
internal data class EventoPendiente(
    val id: String,
    val uid: String,
    val tipo: String,
    val contenido: String,
    val fecha: Long
)

internal class ColaPendientes(contexto: Context, private val numero: Long) {
    private val archivo = AtomicFile(File(contexto.filesDir, "pendientes-$numero.cifrado"))

    companion object {
        private val cerrojo = Any()
        private const val MAX_EVENTOS = 500
    }

    private fun leer(): MutableList<EventoPendiente> {
        val cifrado = try {
            archivo.openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: FileNotFoundException) {
            if (archivo.baseFile.exists()) throw e
            return mutableListOf()
        }
        val arreglo = JSONArray(Seguridad.descifrar(cifrado, numero))
        return MutableList(arreglo.length()) { indice ->
            val item = arreglo.getJSONObject(indice)
            EventoPendiente(
                id = item.getString("id"),
                uid = item.getString("uid"),
                tipo = item.getString("tipo"),
                contenido = item.getString("contenido"),
                fecha = item.getLong("fecha")
            )
        }
    }

    private fun escribir(items: List<EventoPendiente>) {
        val arreglo = JSONArray()
        items.forEach { item ->
            arreglo.put(JSONObject()
                .put("id", item.id)
                .put("uid", item.uid)
                .put("tipo", item.tipo)
                .put("contenido", item.contenido)
                .put("fecha", item.fecha))
        }
        val cifrado = Seguridad.cifrar(arreglo.toString(), numero)
        val salida = archivo.startWrite()
        try {
            salida.write(cifrado.toByteArray(Charsets.UTF_8))
            archivo.finishWrite(salida)
        } catch (e: Exception) {
            archivo.failWrite(salida)
            throw e
        }
    }

    fun agregar(uid: String?, tipo: String, cuerpo: JSONObject): EventoPendiente = synchronized(cerrojo) {
        require(tipo == "sos" || tipo == "medicion") { "Evento no admitido" }
        val items = leer()
        if (items.size >= MAX_EVENTOS) {
            // En caso de espacio limitado, priorizar los SOS.
            val anterior = items.indexOfFirst { it.tipo == "medicion" }
            check(anterior >= 0) { "Almacén SOS lleno; no es seguro descartar alertas." }
            items.removeAt(anterior)
        }
        val nuevo = EventoPendiente(
            id = UUID.randomUUID().toString().replace("-", ""),
            uid = uid.orEmpty(),
            tipo = tipo,
            contenido = cuerpo.toString(),
            fecha = System.currentTimeMillis()
        )
        if (tipo == "sos") {
            val posicion = items.indexOfFirst { it.tipo != "sos" }
            if (posicion < 0) items.add(nuevo) else items.add(posicion, nuevo)
        } else items.add(nuevo)
        escribir(items)
        nuevo
    }

    // Se asocian alertas sin UID solo después de un inicio de sesión Firebase
    // explícito realizado por esta misma cuenta local del Usuario.
    fun asociarSinUid(uid: String) = synchronized(cerrojo) {
        require(uid.isNotBlank())
        val items = leer()
        if (items.any { it.uid.isEmpty() }) {
            escribir(items.map { if (it.uid.isEmpty()) it.copy(uid = uid) else it })
        }
    }

    fun primero(): EventoPendiente? = synchronized(cerrojo) { leer().firstOrNull() }

    fun contiene(id: String): Boolean = synchronized(cerrojo) { leer().any { it.id == id } }

    fun quitar(id: String) = synchronized(cerrojo) {
        val items = leer()
        if (items.removeAll { it.id == id }) escribir(items)
    }

    fun cantidad(): Int = synchronized(cerrojo) { leer().size }
}
