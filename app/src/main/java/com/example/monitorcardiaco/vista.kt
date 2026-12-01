package com.example.monitorcardiaco

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import com.google.firebase.firestore.ListenerRegistration

data class EstadoPantalla(
    val preparado: Boolean = false,
    val hayCuentas: Boolean = false,
    val usuario: Usuario? = null,
    val usuarios: List<Usuario> = emptyList(),
    val datos: JSONObject? = null,
    val conectado: Boolean = false,
    val ocupado: Boolean = false,
    val mensaje: String = "",
    val errorConexion: String = "",
    val firebaseUid: String? = null,
    val codigoVinculacion: String = "",
    val estadoVinculacion: String = "",
    val usuariosVinculados: List<UsuarioVinculado> = emptyList(),
    val eventosPorUsuario: Map<String, List<EventoCompartido>> = emptyMap(),
    val erroresPorUsuario: Map<String, String> = emptyMap(),
    val errorCompartir: String = ""
)

class Vista(app: Application) : AndroidViewModel(app) {
    private val base = BaseDatos(app)
    private val bluetooth = ConexionBluetooth(app)
    private val historial = HistorialPulso(app.filesDir)
    private val compartir = CompartirDatos(app)
    private val interno = MutableStateFlow(EstadoPantalla())
    val estado = interno.asStateFlow()
    private val escuchas = mutableListOf<ListenerRegistration>()
    private var generacionDeEscuchas = 0
    private var operacion: Job? = null
    private var consulta: Job? = null
    private var visible = false
    private var consultar = false
    private var ultimoRegistro = 0L
    private var ultimoRegistroCompartido = 0L

    init {
        ejecutar {
            val existen = withContext(Dispatchers.IO) { base.hayCuentas() }
            interno.update { it.copy(preparado = true, hayCuentas = existen) }
            ""
        }
    }

    fun avisar(texto: String) { interno.update { it.copy(mensaje = texto) } }

    fun crearAdministrador(nombre: String, clave: String, repetida: String) {
        ejecutar {
            avisar("Creando administrador…")
            require(clave == repetida) { "Las contraseñas no coinciden" }
            withContext(Dispatchers.IO) { base.crearAdministrador(nombre, clave) }
            interno.update { it.copy(hayCuentas = true) }
            "Administrador creado. Ya puedes iniciar sesión sin conectar el ESP."
        }
    }

    fun iniciarSesion(nombre: String, clave: String) {
        ejecutar {
            avisar("Validando usuario y contraseña…")
            val usuario = withContext(Dispatchers.IO) { base.entrar(nombre, clave) }
            val lista = withContext(Dispatchers.IO) {
                if (usuario.rol == "administrador") base.listar(usuario.numero) else emptyList()
            }
            interno.update { it.copy(usuario = usuario, usuarios = lista, datos = null, errorConexion = "") }
            actualizarFirebase(usuario)
            "Sesión local iniciada. La conexión al ESP es independiente."
        }
    }

    fun generarRecuperacion(mostrarCodigo: (String) -> Unit) {
        val usuario = interno.value.usuario ?: return
        ejecutar {
            val codigo = withContext(Dispatchers.IO) { base.generarRecuperacion(usuario.numero) }
            mostrarCodigo(codigo)
            "Código generado. Cualquier código anterior quedó invalidado."
        }
    }

    fun recuperarCuenta(nombre: String, codigo: String, clave: String, repetida: String) {
        ejecutar {
            require(clave == repetida) { "Las contraseñas no coinciden" }
            withContext(Dispatchers.IO) { base.recuperarCuenta(nombre, codigo, clave) }
            "Contraseña actualizada. Ya puedes iniciar sesión."
        }
    }

    fun autenticarFirebase(correo: String, clave: String, crear: Boolean) {
        val usuario = interno.value.usuario ?: return
        ejecutar {
            val uid = withContext(Dispatchers.IO) { compartir.autenticar(correo, clave, crear) }
            interno.update {
                it.copy(firebaseUid = uid, codigoVinculacion = "", estadoVinculacion = "", errorCompartir = "", usuariosVinculados = emptyList(),
                    eventosPorUsuario = emptyMap(), erroresPorUsuario = emptyMap())
            }
            cargarVinculos(usuario)
            if (crear) "Cuenta Firebase creada y conectada."
            else "Sesión Firebase iniciada."
        }
    }

    fun cerrarSesionFirebase() {
        detenerEscuchas()
        compartir.cerrarSesion()
        interno.update {
            it.copy(firebaseUid = null, usuariosVinculados = emptyList(), eventosPorUsuario = emptyMap(),
                erroresPorUsuario = emptyMap(), codigoVinculacion = "", estadoVinculacion = "", errorCompartir = "")
        }
    }

    fun crearCodigoVinculacion() {
        val usuario = interno.value.usuario ?: return
        if (usuario.rol != "usuario") return
        ejecutar {
            interno.update { it.copy(estadoVinculacion = "Generando código…", codigoVinculacion = "") }
            try {
                val codigo = withContext(Dispatchers.IO) { compartir.crearCodigo(usuario.numero) }
                interno.update { it.copy(codigoVinculacion = codigo, estadoVinculacion = "Código listo para copiar.") }
                "Código creado. Vence en 10 minutos y solo se puede usar una vez."
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val mensaje = error.message ?: "No se pudo generar el código."
                interno.update { it.copy(estadoVinculacion = mensaje) }
                mensaje
            }
        }
    }

    fun aceptarCodigoVinculacion(codigo: String, nombre: String, alVincular: () -> Unit) {
        val usuario = interno.value.usuario ?: return
        if (usuario.rol != "monitor") return
        ejecutar {
            interno.update { it.copy(estadoVinculacion = "Vinculando usuario…") }
            val vinculado = try {
                withContext(Dispatchers.IO) { compartir.aceptarCodigo(usuario.numero, codigo, nombre) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val mensaje = error.message ?: "No se pudo vincular al usuario."
                interno.update { it.copy(estadoVinculacion = mensaje) }
                return@ejecutar mensaje
            }
            interno.update { it.copy(estadoVinculacion = "Usuario vinculado: ${vinculado.nombre}.") }
            alVincular()
            interno.update { it.copy(errorCompartir = "") }
            cargarVinculos(usuario)
            "Usuario vinculado: ${vinculado.nombre}."
        }
    }

    fun guardarUsuario(nombre: String, clave: String, rol: String, activo: Boolean) {
        val administrador = interno.value.usuario ?: return
        ejecutar {
            val lista = withContext(Dispatchers.IO) {
                base.guardar(administrador.numero, nombre, clave, rol, activo)
                base.listar(administrador.numero)
            }
            interno.update { it.copy(usuarios = lista) }
            "Cuenta local guardada"
        }
    }

    fun eliminarUsuario(numero: Long) {
        val administrador = interno.value.usuario ?: return
        ejecutar {
            val lista = withContext(Dispatchers.IO) {
                base.eliminar(administrador.numero, numero)
                base.listar(administrador.numero)
            }
            interno.update { it.copy(usuarios = lista) }
            "Cuenta local eliminada"
        }
    }

    fun guardarEquipo(nombre: String, ip: String, usuario: String, clave: String) {
        val administrador = interno.value.usuario ?: return
        ejecutar {
            withContext(Dispatchers.IO) { base.guardarEquipo(administrador.numero, nombre, ip, usuario, clave) }
            "Conexión guardada en este teléfono. No se creó ninguna cuenta en el ESP."
        }
    }

    private fun peticionEquipo(equipo: Sesion, ruta: String, cuerpo: JSONObject? = null): JSONObject =
        if (macBluetoothValida(equipo.ip)) bluetooth.peticion(equipo, ruta, cuerpo)
        else Conexion(equipo).peticion(ruta, cuerpo)

    suspend fun usaBluetooth(): Boolean? {
        val usuario = interno.value.usuario ?: return null
        return try {
            withContext(Dispatchers.IO) {
                macBluetoothValida(base.leerEquipo(usuario.numero).ip)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            avisar(error.message ?: "Revisa la configuración de conexión al ESP.")
            null
        }
    }

    fun conectar() {
        if (interno.value.usuario == null) return
        consultar = true
        empezarConsulta()
    }

    fun empezarConsulta() {
        visible = true
        if (!consultar || consulta?.isActive == true || interno.value.usuario == null) return
        consulta = viewModelScope.launch {
            while (isActive && visible) {
                val usuario = interno.value.usuario ?: break
                try {
                    val datos = withContext(Dispatchers.IO) {
                        val actual = base.comprobarUsuario(usuario.numero)
                        check(actual.rol == usuario.rol) { "El rol cambió; vuelve a iniciar sesión" }
                        val respuesta = peticionEquipo(base.leerEquipo(usuario.numero), "/status")
                        check(respuesta.getString("role") == rolDelEquipo(actual.rol)) {
                            "El rol del ESP no coincide con la cuenta local. Revisa la configuración."
                        }
                        // No interpretar campos ausentes como mediciones válidas.
                        respuesta.getBoolean("signal")
                        respuesta.getInt("bpm")
                        respuesta.getLong("uptime")
                        respuesta.optJSONObject("alert")?.let { alerta ->
                            alerta.getString("kind")
                            alerta.getLong("uptime")
                            if (alerta.has("lat")) {
                                val latitud = alerta.getDouble("lat")
                                val longitud = alerta.getDouble("lon")
                                val precision = alerta.getDouble("accuracy")
                                check(latitud.isFinite() && latitud in -90.0..90.0 &&
                                        longitud.isFinite() && longitud in -180.0..180.0 && precision.isFinite() && precision >= 0) {
                                    "El ESP devolvió una ubicación inválida"
                                }
                            }
                        }
                        respuesta
                    }
                    interno.update { it.copy(datos = datos, conectado = true, errorConexion = "") }
                    if (usuario.rol == "usuario" && datos.getBoolean("signal")) {
                        try {
                            guardarRegistro(usuario.numero, datos)
                        } catch (e: CancellationException) { throw e
                        } catch (_: Exception) { avisar("Hay medición, pero no se pudo guardar el registro cifrado") }
                        if (System.currentTimeMillis() - ultimoRegistroCompartido >= 10000) {
                            ultimoRegistroCompartido = System.currentTimeMillis()
                            try {
                                withContext(Dispatchers.IO) {
                                    val uid = compartir.usuarioActualSiConfigurado()
                                    val clave = compartir.clavePropia(usuario.numero)
                                    if (uid != null && clave != null) {
                                        compartir.publicar(uid, clave, "medicion",
                                            JSONObject().put("bpm", datos.getInt("bpm")).put("signal", true))
                                    }
                                }
                                interno.update { it.copy(errorCompartir = "") }
                            } catch (e: CancellationException) { throw e
                            } catch (e: Exception) {
                                interno.update {
                                    it.copy(errorCompartir = "No se pudo compartir la medición: ${e.message ?: "error Firebase"}")
                                }
                            }
                        }
                    }
                } catch (e: CancellationException) { throw e
                } catch (e: Exception) {
                    interno.update { it.copy(conectado = false, datos = null, errorConexion = e.message ?: "No se pudo consultar el ESP") }
                }
                delay(2000)
            }
        }
    }

    private suspend fun guardarRegistro(numero: Long, datos: JSONObject) {
        val ahora = System.currentTimeMillis()
        val instante = SystemClock.elapsedRealtime()
        if (ultimoRegistro != 0L && instante - ultimoRegistro < 10000) return
        val bpm = datos.getInt("bpm")
        if (bpm <= 0) return
        val medicion = MedicionPulso(ahora, bpm, estadoPulso(datos, bpm))
        withContext(Dispatchers.IO) { historial.guardar(numero, medicion) }
        ultimoRegistro = instante
    }

    internal fun abrirHistorial(mostrar: (ResumenHistorialPulso) -> Unit) {
        val usuario = interno.value.usuario ?: return
        if (usuario.rol != "usuario") return
        ejecutar {
            val registros = withContext(Dispatchers.IO) {
                check(base.comprobarUsuario(usuario.numero).rol == "usuario") { "Acceso denegado" }
                historial.leer(usuario.numero)
            }
            if (interno.value.usuario?.numero == usuario.numero) mostrar(registros)
            ""
        }
    }

    fun detenerConsulta() {
        visible = false
        consulta?.cancel()
        consulta = null
        bluetooth.cerrar()
    }

    fun desconectar() {
        consultar = false
        consulta?.cancel(); consulta = null
        bluetooth.cerrar()
        interno.update { it.copy(conectado = false, datos = null, errorConexion = "") }
    }

    fun cerrarSesion() {
        desconectar()
        operacion?.cancel(); operacion = null
        cerrarSesionFirebase()
        ultimoRegistro = 0
        ultimoRegistroCompartido = 0
        interno.value = EstadoPantalla(preparado = true, hayCuentas = true)
    }

    fun guardarUmbrales(bajo: Int, alto: Int) {
        val usuario = interno.value.usuario ?: return
        ejecutar {
            require(bajo in 30..150 && alto in 60..220 && bajo < alto) { "Umbrales inválidos" }
            withContext(Dispatchers.IO) {
                check(base.comprobarUsuario(usuario.numero).rol == "administrador") { "Acceso denegado" }
                peticionEquipo(base.leerEquipo(usuario.numero), "/config", JSONObject().put("low", bajo).put("high", alto))
            }
            "Umbrales guardados en el ESP"
        }
    }

    fun enviarSos() {
        val usuario = interno.value.usuario ?: return
        ejecutar {
            withContext(Dispatchers.IO) {
                check(base.comprobarUsuario(usuario.numero).rol == "usuario") { "Acceso denegado" }
            }
            avisar("Buscando ubicación hasta 8 segundos…")
            val ubicacion = getApplication<Application>().obtenerUbicacion()
            val cuerpo = JSONObject().put("kind", "manual")
            if (ubicacion != null) {
                cuerpo.put("lat", ubicacion.latitude)
                    .put("lon", ubicacion.longitude)
                    .put("accuracy", ubicacion.accuracy.toDouble())
            }
            val lugar = if (ubicacion == null) "sin ubicación" else "con ubicación"

            // El envío remoto es INDEPENDIENTE del ESP8266. Si Bluetooth o Wi-Fi
            // con el sensor fallan, el monitor debe poder recibir igualmente el SOS.
            avisar("Enviando SOS a Firebase…")
            val uid = compartir.usuarioActualSiConfigurado()
            val clave = compartir.clavePropia(usuario.numero)
            var firebaseConfirmado = false
            var detalleFirebase = ""
            if (uid == null || clave == null) {
                detalleFirebase = "Inicia sesión en Firebase y genera el código de vinculación del usuario."
            } else {
                try {
                    // Un fallo de red no debe bloquear indefinidamente el botón SOS.
                    firebaseConfirmado = withTimeoutOrNull(12000L) {
                        withContext(Dispatchers.IO) {
                            compartir.publicar(uid, clave, "sos", cuerpo)
                        }
                        true
                    } == true
                    if (!firebaseConfirmado) {
                        detalleFirebase = "No hubo confirmación del servidor en 12 segundos. Puede haber un envío pendiente."
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    detalleFirebase = e.message ?: "Error al publicar en Firebase."
                }
            }

            // Se intenta registrar también el SOS en el ESP, pero su error no
            // cancela ni revierte el envío remoto al monitor.
            var espConfirmado = false
            var detalleEsp = ""
            try {
                val equipo = withContext(Dispatchers.IO) { base.leerEquipo(usuario.numero) }
                withContext(Dispatchers.IO) { peticionEquipo(equipo, "/alert", cuerpo) }
                espConfirmado = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                detalleEsp = e.message ?: "El ESP8266 no respondió."
            }

            interno.update {
                it.copy(errorCompartir = if (firebaseConfirmado) "" else "SOS remoto sin confirmar: $detalleFirebase")
            }
            when {
                firebaseConfirmado && espConfirmado ->
                    "SOS confirmado en Firebase ($lugar) y registrado en el ESP."
                firebaseConfirmado ->
                    "SOS confirmado en Firebase ($lugar). ESP sin respuesta: $detalleEsp"
                espConfirmado ->
                    "SOS registrado en el ESP, pero NO confirmado en Firebase: $detalleFirebase"
                else ->
                    "SOS NO confirmado en Firebase ni en el ESP. Firebase: $detalleFirebase. ESP: $detalleEsp"
            }
        }
    }

    private suspend fun actualizarFirebase(usuario: Usuario) {
        val uid = compartir.usuarioActualSiConfigurado()
        interno.update { it.copy(firebaseUid = uid, codigoVinculacion = "", estadoVinculacion = "", errorCompartir = "") }
        cargarVinculos(usuario)
    }

    private fun detenerEscuchas() {
        generacionDeEscuchas++
        escuchas.forEach { it.remove() }
        escuchas.clear()
    }

    private suspend fun cargarVinculos(usuario: Usuario) {
        detenerEscuchas()
        val generacion = generacionDeEscuchas
        if (usuario.rol != "monitor" || interno.value.firebaseUid == null) return
        val vinculos = try {
            withContext(Dispatchers.IO) { compartir.restaurarVinculos(usuario.numero) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            interno.update { it.copy(errorCompartir = error.message ?: "No se pudieron abrir los vínculos guardados.") }
            return
        }
        if (generacion != generacionDeEscuchas) return
        val usuarios = vinculos.map(VinculoCompartido::usuario)
        val ids = usuarios.map(UsuarioVinculado::uid).toSet()
        interno.update {
            it.copy(usuariosVinculados = usuarios, eventosPorUsuario = it.eventosPorUsuario.filterKeys(ids::contains),
                erroresPorUsuario = it.erroresPorUsuario.filterKeys(ids::contains))
        }
        vinculos.forEach { vinculo ->
            val uid = vinculo.usuario.uid
            val escucha = compartir.observar(uid, vinculo.clave, { nuevos ->
                if (generacion == generacionDeEscuchas) interno.update {
                    it.copy(eventosPorUsuario = it.eventosPorUsuario + (uid to nuevos),
                        erroresPorUsuario = it.erroresPorUsuario - uid)
                }
            }, { error ->
                if (generacion == generacionDeEscuchas) interno.update {
                    it.copy(eventosPorUsuario = it.eventosPorUsuario - uid,
                        erroresPorUsuario = it.erroresPorUsuario + (uid to error))
                }
            })
            escuchas.add(escucha)
        }
    }

    private fun ejecutar(tarea: suspend () -> String) {
        if (operacion?.isActive == true) return
        interno.update { it.copy(ocupado = true) }
        operacion = viewModelScope.launch {
            try {
                val mensaje = tarea()
                interno.update { it.copy(ocupado = false, mensaje = mensaje) }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                interno.update { it.copy(ocupado = false, mensaje = e.message ?: "No se pudo completar la operación") }
            }
        }
    }

    override fun onCleared() {
        detenerEscuchas()
        base.close()
        super.onCleared()
    }
}
