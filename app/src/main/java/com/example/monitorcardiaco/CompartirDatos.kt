package com.example.monitorcardiaco

import android.content.Context
import android.util.AtomicFile
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class EventoCompartido(val texto: String, val momento: Long)
data class UsuarioVinculado(val uid: String, val nombre: String)
data class VinculoCompartido(val usuario: UsuarioVinculado, val clave: ByteArray)

class CompartirDatos(private val contexto: Context) {
    private val aplicacion: FirebaseApp
        get() = FirebaseApp.getApps(contexto).firstOrNull()
            ?: FirebaseApp.initializeApp(contexto)
            ?: error("Falta app/google-services.json y configurar Firebase en este proyecto.")

    private val autenticacion: FirebaseAuth
        get() = FirebaseAuth.getInstance(aplicacion)

    private val firestore: FirebaseFirestore
        get() = FirebaseFirestore.getInstance(aplicacion)

    private val funciones: FirebaseFunctions
        get() = FirebaseFunctions.getInstance(aplicacion, "us-central1")

    fun usuarioActual(): String? = autenticacion.currentUser?.uid

    fun usuarioActualSiConfigurado(): String? {
        val existente = FirebaseApp.getApps(contexto).firstOrNull() ?: return null
        return FirebaseAuth.getInstance(existente).currentUser?.uid
    }

    fun clavePropia(numeroLocal: Long): ByteArray? = AlmacenCompartido(contexto, numeroLocal).leerClavePropia()

    suspend fun autenticar(correo: String, clave: String, crear: Boolean): String {
        require(correo.trim().isNotEmpty() && clave.length >= 6) {
            "Escribe un correo y una contraseña de al menos 6 caracteres para Firebase."
        }
        val credenciales = if (crear) {
            autenticacion.createUserWithEmailAndPassword(correo.trim(), clave).esperar()
        } else {
            autenticacion.signInWithEmailAndPassword(correo.trim(), clave).esperar()
        }
        return checkNotNull(credenciales.user).uid
    }

    fun cerrarSesion() {
        FirebaseApp.getApps(contexto).firstOrNull()?.let {
            FirebaseAuth.getInstance(it).signOut()
        }
    }

    suspend fun crearCodigo(numeroLocal: Long): String {
        checkNotNull(usuarioActual()) { "Inicia sesión en Cuenta Firebase primero." }
        val almacen = AlmacenCompartido(contexto, numeroLocal)
        val clave = almacen.leerClavePropia() ?: ByteArray(32).also {
            SecureRandom().nextBytes(it)
            almacen.guardarClavePropia(it)
        }
        val codigo = CodigoVinculacion.generar()
        val envoltura = CodigoVinculacion.envolver(clave, codigo)
        val resultado = llamarVinculacion("crearCodigoVinculacion", mapOf("code" to codigo, "wrappedKey" to envoltura))
        check(resultado["inviteId"] is String) { "Firebase no confirmó la invitación. Intenta de nuevo." }
        return codigo
    }

    private suspend fun llamarVinculacion(nombre: String, datos: Map<String, Any>): Map<*, *> {
        val usuario = checkNotNull(autenticacion.currentUser) { "Inicia sesión en Cuenta Firebase primero." }
        val hostDemo = BuildConfig.FIREBASE_DEMO_HOST
        val funcion = if (hostDemo.isEmpty()) {
            funciones.getHttpsCallable(nombre)
        } else {
            funciones.getHttpsCallableFromUrl(
                URL("http://$hostDemo:5001/demo-cardiomonitor/us-central1/$nombre")
            )
        }
        funcion.setTimeout(12, TimeUnit.SECONDS)
        try {
            val respuesta = try {
                funcion.call(datos).esperar()
            } catch (error: FirebaseFunctionsException) {
                if (error.code != FirebaseFunctionsException.Code.UNAUTHENTICATED) throw error
                val token = withTimeoutOrNull(12_000L) { usuario.getIdToken(true).esperar().token }
                check(!token.isNullOrBlank() && autenticacion.currentUser?.uid == usuario.uid) {
                    "Cierra la sesión de Firebase y vuelve a ingresar."
                }
                funcion.call(datos).esperar()
            }
            return respuesta.data as? Map<*, *> ?: error("Firebase devolvió una respuesta de vinculación inválida.")
        } catch (_: FirebaseAuthInvalidUserException) {
            error("La cuenta Firebase ya no está disponible. Vuelve a iniciar sesión o créala en el emulador.")
        } catch (_: FirebaseNetworkException) {
            error(mensajeSinConexion())
        } catch (error: FirebaseFunctionsException) {
            when (error.code) {
                FirebaseFunctionsException.Code.UNAUTHENTICATED -> error("Cierra la sesión de Firebase y vuelve a ingresar.")
                FirebaseFunctionsException.Code.DEADLINE_EXCEEDED,
                FirebaseFunctionsException.Code.UNAVAILABLE -> error(mensajeSinConexion())
                FirebaseFunctionsException.Code.NOT_FOUND -> {
                    val mensaje = error.message.orEmpty()
                    if (hostDemo.isNotEmpty() && (nombre == "crearCodigoVinculacion" ||
                            mensaje.isBlank() || mensaje == "NOT_FOUND")
                    ) {
                        error("No se encontró $nombre en $hostDemo:5001. Inicia Functions en el PC con el proyecto demo-cardiomonitor.")
                    }
                    throw error
                }
                FirebaseFunctionsException.Code.INTERNAL -> {
                    if (BuildConfig.FIREBASE_DEMO_HOST.isNotEmpty()) {
                        error("Firebase local no pudo procesar el vínculo. Revisa el error de Functions en la terminal del PC.")
                    }
                    throw error
                }
                else -> throw error
            }
        }
    }

    private fun mensajeSinConexion(): String =
        if (BuildConfig.FIREBASE_DEMO_HOST.isEmpty()) "No se pudo conectar al servicio de vinculación de Firebase."
        else "No se pudo conectar con Firebase local en ${BuildConfig.FIREBASE_DEMO_HOST}. Revisa el Wi‑Fi y los emuladores del PC."

    suspend fun aceptarCodigo(numeroLocal: Long, codigoIngresado: String, nombreIngresado: String): UsuarioVinculado {
        val monitorUid = checkNotNull(usuarioActual()) { "Inicia sesión en Firebase primero." }
        val nombre = nombreIngresado.trim()
        require(nombre.length in 1..40) { "Escribe un nombre de hasta 40 caracteres para identificar al usuario." }
        val codigo = normalizarCodigoVinculacion(codigoIngresado)
        require(codigo.matches(Regex("[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{16}"))) {
            "El código debe tener 16 caracteres."
        }
        val resultado = llamarVinculacion("redimirCodigoVinculacion", mapOf("code" to codigo))
        val usuarioUid = resultado["ownerUid"] as? String ?: error("La invitación no identifica al usuario.")
        val invitacion = resultado["inviteId"] as? String ?: error("La invitación no es válida.")
        val documento = firestore.collection("users").document(usuarioUid)
            .collection("invites").document(invitacion).get().esperar()
        val envoltura = documento.get("wrappedKey") as? Map<*, *>
            ?: error("No se encontró la clave cifrada del vínculo.")
        val clave = CodigoVinculacion.desenvolver(envoltura, codigo)
        val vinculo = UsuarioVinculado(usuarioUid, nombre)
        AlmacenCompartido(contexto, numeroLocal).guardarVinculo(vinculo, monitorUid, clave)
        return vinculo
    }

    suspend fun publicar(uid: String, clave: ByteArray, tipo: String, contenido: JSONObject) {
        check(usuarioActual() == uid) { "La sesión de Firebase cambió; vuelve a iniciar sesión." }
        val cifrado = CodigoVinculacion.cifrar(clave, JSONObject()
            .put("type", tipo)
            .put("content", contenido)
            .toString())
        firestore.collection("users").document(uid).collection("events")
            .add(mapOf(
                "iv" to cifrado.getString("iv"),
                "ciphertext" to cifrado.getString("ciphertext"),
                "createdAt" to com.google.firebase.firestore.FieldValue.serverTimestamp()
            )).esperar()
    }

    fun observar(
        usuarioUid: String,
        clave: ByteArray,
        alCambiar: (List<EventoCompartido>) -> Unit,
        alFallar: (String) -> Unit
    ): ListenerRegistration {
        return firestore.collection("users").document(usuarioUid).collection("events")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(100)
            .addSnapshotListener { instantanea, error ->
                if (error != null) {
                    alFallar(error.message ?: "No se pudieron cargar los datos compartidos.")
                    return@addSnapshotListener
                }
                try {
                    val eventos = instantanea?.documents.orEmpty().map { documento ->
                        val cifrado = JSONObject()
                            .put("iv", documento.getString("iv"))
                            .put("ciphertext", documento.getString("ciphertext"))
                        val claro = JSONObject(CodigoVinculacion.descifrar(clave, cifrado))
                        EventoCompartido(
                            descripcionEvento(claro),
                            documento.getTimestamp("createdAt")?.toDate()?.time ?: 0L
                        )
                    }
                    alCambiar(eventos)
                } catch (e: Exception) {
                    alFallar(e.message ?: "No se pudieron descifrar los datos compartidos.")
                }
            }
    }

    fun restaurarVinculos(numeroLocal: Long): List<VinculoCompartido> =
        AlmacenCompartido(contexto, numeroLocal).leerVinculos(checkNotNull(usuarioActual()))

    private fun descripcionEvento(evento: JSONObject): String {
        val contenido = evento.getJSONObject("content")
        return when (evento.getString("type")) {
            "medicion" -> "${contenido.getInt("bpm")} BPM"
            "sos" -> if (contenido.has("lat") && contenido.has("lon")) {
                val lugar = "${contenido.getDouble("lat")}, ${contenido.getDouble("lon")}"
                val precision = if (contenido.has("accuracy")) " (±${contenido.getDouble("accuracy")} m)" else ""
                "SOS · $lugar$precision"
            } else "SOS · Sin ubicación"
            else -> "Evento compartido"
        }
    }
}

internal fun normalizarCodigoVinculacion(texto: String): String =
    texto.filterNot { it.isWhitespace() || it == '-' }.uppercase(Locale.ROOT)

private class AlmacenCompartido(contexto: Context, private val numero: Long) {
    private val archivo = AtomicFile(File(contexto.filesDir, "compartir-$numero.json"))

    @Synchronized
    fun leerClavePropia(): ByteArray? {
        val datos = leerJson()
        if (!datos.has("ownKey")) return null
        return Base64.getDecoder().decode(Seguridad.descifrar(datos.getString("ownKey"), numero))
    }

    @Synchronized
    fun guardarClavePropia(clave: ByteArray) {
        val datos = leerJson()
        datos.put("ownKey", Seguridad.cifrar(Base64.getEncoder().encodeToString(clave), numero))
        guardarJson(datos)
    }

    @Synchronized
    fun guardarVinculo(usuario: UsuarioVinculado, monitorUid: String, clave: ByteArray) {
        val datos = leerJson()
        val vinculos = datos.optJSONObject("links") ?: JSONObject()
        val identificador = "$monitorUid:${usuario.uid}"
        val vinculo = JSONObject()
            .put("uid", usuario.uid)
            .put("nombre", usuario.nombre)
            .put("clave", Base64.getEncoder().encodeToString(clave))
        vinculos.put(identificador, Seguridad.cifrar(vinculo.toString(), numero))
        vinculos.remove(usuario.uid)
        datos.put("links", vinculos)
        guardarJson(datos)
    }

    @Synchronized
    fun leerVinculos(monitorUid: String): List<VinculoCompartido> {
        val vinculos = leerJson().optJSONObject("links") ?: return emptyList()
        return vinculos.keys().asSequence()
            .filter { id ->
                if (':' in id) id.startsWith("$monitorUid:") else !vinculos.has("$monitorUid:$id")
            }
            .map { id ->
                val claro = Seguridad.descifrar(vinculos.getString(id), numero)
                if (':' in id) {
                    val datos = JSONObject(claro)
                    val usuario = UsuarioVinculado(datos.getString("uid"), datos.getString("nombre"))
                    VinculoCompartido(usuario, Base64.getDecoder().decode(datos.getString("clave")))
                } else {
                    // Los vínculos antiguos guardaban únicamente la clave.
                    VinculoCompartido(UsuarioVinculado(id, "Usuario ${id.takeLast(8)}"), Base64.getDecoder().decode(claro))
                }
            }
            .sortedWith(compareBy<VinculoCompartido> { it.usuario.nombre.lowercase(Locale.ROOT) }.thenBy { it.usuario.uid })
            .toList()
    }

    private fun leerJson(): JSONObject {
        if (!archivo.baseFile.exists()) return JSONObject()
        return archivo.openRead().use { JSONObject(it.bufferedReader().readText()) }
    }

    private fun guardarJson(datos: JSONObject) {
        var salida: java.io.FileOutputStream? = null
        try {
            salida = archivo.startWrite()
            salida.write(datos.toString().toByteArray(Charsets.UTF_8))
            archivo.finishWrite(salida)
        } catch (e: Exception) {
            if (salida != null) archivo.failWrite(salida)
            throw e
        }
    }
}

private object CodigoVinculacion {
    private const val ALFABETO = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val ITERACIONES = 600_000
    private val aleatorio = SecureRandom()

    fun generar(): String = buildString(16) {
        repeat(16) { append(ALFABETO[aleatorio.nextInt(ALFABETO.length)]) }
    }

    fun envolver(clave: ByteArray, codigo: String): Map<String, String> {
        val sal = ByteArray(16).also(aleatorio::nextBytes)
        val cifrador = Cipher.getInstance("AES/GCM/NoPadding")
        cifrador.init(Cipher.ENCRYPT_MODE, derivar(codigo, sal))
        return mapOf(
            "salt" to codificar(sal),
            "iv" to codificar(cifrador.iv),
            "ciphertext" to codificar(cifrador.doFinal(clave))
        )
    }

    fun desenvolver(envoltura: Map<*, *>, codigo: String): ByteArray {
        val sal = decodificar(envoltura["salt"] as? String ?: error("Sal inválida."))
        val iv = decodificar(envoltura["iv"] as? String ?: error("Vector de cifrado inválido."))
        val contenido = decodificar(envoltura["ciphertext"] as? String ?: error("Clave cifrada inválida."))
        require(sal.size == 16 && iv.size == 12) { "Invitación cifrada inválida." }
        val cifrador = Cipher.getInstance("AES/GCM/NoPadding")
        cifrador.init(Cipher.DECRYPT_MODE, derivar(codigo, sal), GCMParameterSpec(128, iv))
        return cifrador.doFinal(contenido).also { require(it.size == 32) { "Clave compartida inválida." } }
    }

    fun cifrar(clave: ByteArray, texto: String): JSONObject {
        val cifrador = Cipher.getInstance("AES/GCM/NoPadding")
        cifrador.init(Cipher.ENCRYPT_MODE, SecretKeySpec(clave, "AES"))
        return JSONObject().put("iv", codificar(cifrador.iv))
            .put("ciphertext", codificar(cifrador.doFinal(texto.toByteArray(Charsets.UTF_8))))
    }

    fun descifrar(clave: ByteArray, contenido: JSONObject): String {
        val iv = decodificar(contenido.getString("iv"))
        require(iv.size == 12) { "Dato cifrado inválido." }
        val cifrador = Cipher.getInstance("AES/GCM/NoPadding")
        cifrador.init(Cipher.DECRYPT_MODE, SecretKeySpec(clave, "AES"), GCMParameterSpec(128, iv))
        return String(cifrador.doFinal(decodificar(contenido.getString("ciphertext"))), Charsets.UTF_8)
    }

    private fun derivar(codigo: String, sal: ByteArray): SecretKeySpec {
        val chars = codigo.toCharArray()
        val especificacion = PBEKeySpec(chars, sal, ITERACIONES, 256)
        return try {
            SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(especificacion).encoded, "AES")
        } finally {
            especificacion.clearPassword()
            chars.fill('\u0000')
        }
    }

    private fun codificar(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)
    private fun decodificar(texto: String) = Base64.getDecoder().decode(texto)
}

private suspend fun <T> com.google.android.gms.tasks.Task<T>.esperar(): T =
    suspendCancellableCoroutine { continuacion ->
        addOnSuccessListener { resultado ->
            if (continuacion.isActive) continuacion.resume(resultado)
        }
        addOnFailureListener { error ->
            if (continuacion.isActive) continuacion.resumeWithException(error)
        }
        addOnCanceledListener { continuacion.cancel() }
    }
