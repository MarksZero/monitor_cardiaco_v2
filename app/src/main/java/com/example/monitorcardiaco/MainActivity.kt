package com.example.monitorcardiaco

import android.Manifest
import android.app.AlertDialog
import android.bluetooth.BluetoothManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.PersistableBundle
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private lateinit var modelo: Vista
    private lateinit var caja: LinearLayout
    private lateinit var mensaje: TextView
    private var informe: TextView? = null
    private var valorPulso: TextView? = null
    private var estadoSenal: TextView? = null
    private var indicadorSenal: GradientDrawable? = null
    private var lista: TextView? = null
    private var estadoCompartir: TextView? = null
    private var codigoGenerado: TextView? = null
    private var copiarCodigo: Button? = null
    private var estadoVinculacion: TextView? = null
    private var listaVinculados: LinearLayout? = null
    private var vinculadosVisibles = emptyList<UsuarioVinculado>()
    private val detalleVinculados = mutableMapOf<String, TextView>()
    private var seccion: LinearLayout? = null
    private val contenedor: LinearLayout get() = seccion ?: caja
    private val formatoEvento = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    private var pantalla = ""
    private val botones = mutableListOf<Button>()

    private var accionBluetoothPendiente: (() -> Unit)? = null
    private val permisoBluetooth = registerForActivityResult(ActivityResultContracts.RequestPermission()) { concedido ->
        val accion = accionBluetoothPendiente
        accionBluetoothPendiente = null
        if (concedido) accion?.invoke() else modelo.avisar("Concede el permiso de dispositivos cercanos.")
    }

    private fun conPermisoBluetooth(accion: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            accionBluetoothPendiente = accion
            permisoBluetooth.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else accion()
    }

    private val permisoRed = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) activarMonitoreo() else modelo.avisar("Concede acceso a la red local para consultar el ESP.")
    }

    private val permisoFirebaseLocal = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (!it) modelo.avisar("Concede acceso a la red local para conectar Firebase local.")
    }
    private val permisoUbicacion = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        modelo.enviarSos()
    }

    private val permisoNotificaciones = registerForActivityResult(ActivityResultContracts.RequestPermission()) { concedido ->
        if (!concedido) modelo.avisar(
            "Sin permiso de notificaciones no se mostrarán los avisos de pérdida de señal."
        )
    }

    private fun activarMonitoreo() {
        val usuario = modelo.estado.value.usuario ?: return
        try {
            // Android exige iniciar el servicio mientras la app está visible.
            MonitoreoServicio.iniciar(this, usuario.numero)
            modelo.conectar()
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) permisoNotificaciones.launch(Manifest.permission.POST_NOTIFICATIONS)
        } catch (e: Exception) {
            modelo.avisar("No se pudo iniciar el monitoreo continuo: ${e.message}")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        FirebaseLocal.configurar()
        modelo = ViewModelProvider(this)[Vista::class.java]
        val desplazamiento = ScrollView(this).apply { isFillViewport = true }
        caja = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }
        desplazamiento.addView(caja)
        ViewCompat.setOnApplyWindowInsetsListener(desplazamiento) { vista, bordes ->
            val espacio = bordes.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val teclado = bordes.getInsets(WindowInsetsCompat.Type.ime())
            val inferior = maxOf(espacio.bottom, teclado.bottom)
            val cambio = vista.paddingBottom != inferior
            vista.setPadding(espacio.left, espacio.top, espacio.right, inferior)
            if (cambio && bordes.isVisible(WindowInsetsCompat.Type.ime())) {
                (vista.findFocus() as? EditText)?.let { entrada -> entrada.post { desplazarAlCampo(entrada) } }
            }
            bordes
        }
        setContentView(desplazamiento)
        mensaje = texto("Abriendo cuentas…")
        if (savedInstanceState == null &&
            Build.VERSION.SDK_INT >= 37 &&
            checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") != PackageManager.PERMISSION_GRANTED
        ) {
            permisoFirebaseLocal.launch("android.permission.ACCESS_LOCAL_NETWORK")
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                modelo.estado.collect { estado ->
                    val nueva = when {
                        !estado.preparado -> "cargando"
                        !estado.hayCuentas -> "registro"
                        estado.usuario == null -> "ingreso"
                        else -> "${estado.usuario.numero}:${estado.usuario.rol}"
                    }
                    if (nueva != pantalla) {
                        pantalla = nueva
                        caja.removeAllViews()
                        botones.clear()
                        lista = null
                        informe = null
                        valorPulso = null
                        estadoSenal = null
                        indicadorSenal = null
                        estadoCompartir = null
                        codigoGenerado = null
                        copiarCodigo = null
                        estadoVinculacion = null
                        listaVinculados = null
                        vinculadosVisibles = emptyList()
                        detalleVinculados.clear()
                        when (nueva) {
                            "cargando" -> mensaje = texto("Abriendo cuentas…")
                            "registro" -> mostrarRegistro()
                            "ingreso" -> mostrarIngreso()
                            else -> mostrarUsuario(checkNotNull(estado.usuario))
                        }
                    }
                    mensaje.text = listOf(estado.mensaje, estado.errorConexion, estado.errorCompartir)
                        .filter { it.isNotEmpty() }.joinToString("\n")
                    botones.forEach { it.isEnabled = !estado.ocupado }
                    lista?.text = estado.usuarios.joinToString("\n") {
                        "${it.nombre} · ${it.rol} · ${if (it.activo) "habilitado" else "deshabilitado"}"
                    }
                    mostrarEstadoCompartido(estado)
                    mostrarDatos(estado)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        EstadoMonitoreo.pantallaVisible = true
        if (modelo.estado.value.usuario?.numero == MonitoreoServicio.cuentaActiva(this))
            modelo.conectar()
        else modelo.empezarConsulta()
    }
    override fun onStop() {
        // El servicio toma el control cuando la pantalla se oculta.
        modelo.detenerConsulta()
        EstadoMonitoreo.pantallaVisible = false
        super.onStop()
    }

    private fun texto(contenido: String, tamano: Float = 16f) = TextView(this).apply {
        text = contenido; textSize = tamano; setPadding(0, 12, 0, 12); contenedor.addView(this)
    }

    private fun desplazarAlCampo(campo: EditText) {
        if (campo.hasFocus()) campo.requestRectangleOnScreen(Rect(0, 0, campo.width, campo.height), true)
    }

    private fun campo(titulo: String, clave: Boolean = false) = EditText(this).apply {
        hint = titulo; isSingleLine = true
        inputType = if (clave) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        // No guardar contraseñas en el estado de restauración de la Activity.
        isSaveEnabled = false
        setOnFocusChangeListener { _, enfocado ->
            if (enfocado) post { desplazarAlCampo(this) }
        }
        contenedor.addView(this)
    }

    private fun boton(titulo: String, accion: () -> Unit) = Button(this).apply {
        text = titulo; setOnClickListener { accion() }; contenedor.addView(this); botones.add(this)
    }

    private fun cuerpoMenu(titulo: String, padre: LinearLayout, abierto: Boolean = false): LinearLayout {
        val encabezado = Button(this).apply {
            isAllCaps = false
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
        }
        val cuerpo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(10), dp(8))
        }
        fun desplegar(visible: Boolean) {
            cuerpo.visibility = if (visible) View.VISIBLE else View.GONE
            encabezado.text = if (visible) "▾  $titulo" else "▸  $titulo"
            encabezado.contentDescription = "$titulo, ${if (visible) "expandido" else "contraído"}"
        }
        encabezado.setOnClickListener { desplegar(cuerpo.visibility != View.VISIBLE) }
        desplegar(abierto)
        padre.addView(encabezado, LinearLayout.LayoutParams(-1, -2))
        padre.addView(cuerpo, LinearLayout.LayoutParams(-1, -2))
        return cuerpo
    }

    private fun menu(titulo: String, abierto: Boolean = false, crearContenido: () -> Unit) {
        val anterior = seccion
        seccion = cuerpoMenu(titulo, contenedor, abierto)
        try {
            crearContenido()
        } finally {
            seccion = anterior
        }
    }

    private fun mostrarRegistro() {
        texto("Crear administrador", 24f)
        texto("Configuración inicial de este teléfono. No necesita conexión con el ESP. No hay cuentas predeterminadas.")
        val nombre = campo("Nombre del administrador")
        val clave = campo("Contraseña: al menos 8 caracteres", true)
        val repetida = campo("Repetir contraseña", true)
        boton("Crear administrador") {
            modelo.crearAdministrador(nombre.text.toString(), clave.text.toString(), repetida.text.toString())
            clave.text.clear(); repetida.text.clear()
        }
        mensaje = texto("")
    }

    private fun mostrarIngreso() {
        texto("Iniciar sesión", 24f)
        texto("Usa una cuenta creada en este teléfono. La contraseña de la aplicación no es el token del ESP.")
        val nombre = campo("Usuario")
        val clave = campo("Contraseña", true)
        boton("Entrar") {
            modelo.iniciarSesion(nombre.text.toString(), clave.text.toString())
            clave.text.clear()
        }
        boton("Recuperar contraseña") { mostrarRecuperacion() }
        mensaje = texto("")
    }

    private fun mostrarRecuperacion() {
        val campos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val nombre = EditText(this).apply { hint = "Usuario" }
        val codigo = EditText(this).apply { hint = "Código de recuperación" }
        val clave = EditText(this).apply { hint = "Contraseña nueva" }
        val repetida = EditText(this).apply { hint = "Repetir contraseña nueva" }
        for (entrada in listOf(codigo, clave, repetida)) {
            entrada.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            entrada.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            entrada.isSaveEnabled = false
        }
        listOf(nombre, codigo, clave, repetida).forEach { campos.addView(it) }
        val dialogo = AlertDialog.Builder(this)
            .setTitle("Recuperar contraseña")
            .setView(campos)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Cambiar contraseña") { _, _ ->
                modelo.recuperarCuenta(nombre.text.toString(), codigo.text.toString(),
                    clave.text.toString(), repetida.text.toString())
            }.create()
        dialogo.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialogo.show()
    }

    private fun mostrarUsuario(usuario: Usuario) {
        texto("${usuario.nombre} · ${usuario.rol}", 24f)
        mensaje = texto("")
        if (usuario.rol == "usuario") {
            mostrarTarjetaPulso()
            boton("Ver historial") { modelo.abrirHistorial(::mostrarHistorial) }
            boton("Enviar SOS") {
                permisoUbicacion.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        }
        if (usuario.rol == "monitor") {
            menu("Llamada de emergencia") { mostrarLlamadaEmergencia(usuario) }
            menu("Usuarios vinculados", abierto = true) {
                listaVinculados = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                    .also { contenedor.addView(it) }
            }
        }
        if (usuario.rol == "administrador") {
            menu("Administrar cuentas", crearContenido = ::mostrarAdministracion)
            menu("Configurar acceso al ESP", crearContenido = ::mostrarAccesoEsp)
        }
        menu("Conexión con el equipo") {
            if (usuario.rol != "usuario") mostrarTarjetaPulso()
            boton("Conectar / probar ESP") {
                lifecycleScope.launch {
                    when (modelo.usaBluetooth()) {
                        true -> conPermisoBluetooth { activarMonitoreo() }
                        false -> {
                            if (Build.VERSION.SDK_INT >= 37 &&
                                checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") != PackageManager.PERMISSION_GRANTED
                            ) permisoRed.launch("android.permission.ACCESS_LOCAL_NETWORK")
                            else activarMonitoreo()
                        }
                        null -> Unit
                    }
                }
            }
            boton("Desconectar ESP") { modelo.desconectar() }
            informe = texto("")
            if (usuario.rol == "administrador") {
                val bajo = campo("Umbral inferior (30–150)")
                val alto = campo("Umbral superior (60–220)")
                boton("Guardar umbrales en el ESP") {
                    val inferior = bajo.text.toString().toIntOrNull()
                    val superior = alto.text.toString().toIntOrNull()
                    if (inferior == null || superior == null) modelo.avisar("Escribe ambos umbrales como números")
                    else modelo.guardarUmbrales(inferior, superior)
                }
            }
        }
        if (usuario.rol == "usuario" || usuario.rol == "monitor") mostrarCompartir(usuario)
        menu("Seguridad y sesión") {
            boton("Generar código de recuperación") {
                modelo.generarRecuperacion { codigo ->
                    if (!isFinishing && !isDestroyed) {
                        val dialogo = AlertDialog.Builder(this)
                            .setTitle("Código de recuperación")
                            .setMessage("Guárdalo fuera del teléfono. Solo se puede usar una vez.\n\n$codigo")
                            .setPositiveButton("Entendido", null)
                            .create()
                        dialogo.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                        dialogo.show()
                    }
                }
            }
            boton("Cerrar sesión") { modelo.cerrarSesion() }
        }
    }

    private fun dp(valor: Int) = (valor * resources.displayMetrics.density).roundToInt()

    private fun mostrarTarjetaPulso() {
        val tarjeta = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(18), dp(16), dp(18))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                val color = TextView(context).currentTextColor
                setStroke(dp(1), Color.argb(55, Color.red(color), Color.green(color), Color.blue(color)))
            }
        }
        contenedor.addView(tarjeta, LinearLayout.LayoutParams(-1, -2))
        tarjeta.addView(TextView(this).apply {
            text = "Pulsaciones"
            textSize = 18f
        })
        valorPulso = TextView(this).apply {
            text = "— BPM"
            textSize = 44f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
        }.also { tarjeta.addView(it) }
        indicadorSenal = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.GRAY)
        }
        val estado = LinearLayout(this).apply { gravity = Gravity.CENTER }
        estado.addView(View(this).apply {
            background = indicadorSenal
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(8) })
        estadoSenal = TextView(this).apply { textSize = 14f }.also { estado.addView(it) }
        tarjeta.addView(estado)
    }

    private fun mostrarHistorial(registros: ResumenHistorialPulso) {
        if (isFinishing || isDestroyed) return
        val mediciones = registros.mediciones
        val contenido = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val alertas = mediciones.count { it.estado == EstadoPulso.BAJO || it.estado == EstadoPulso.ALTO }
        contenido.addView(TextView(this).apply {
            text = if (mediciones.isEmpty()) "Aún no hay lecturas para mostrar."
            else "${mediciones.size} mediciones · $alertas fuera de umbral"
            val sinUmbral = mediciones.count { it.estado == null }
            if (sinUmbral > 0) append("\n$sinUmbral sin umbral registrado.")
            if (registros.ilegibles > 0) append("\nRegistros que no se pudieron leer: ${registros.ilegibles}.")
            setPadding(0, 0, 0, dp(10))
        })
        if (mediciones.isNotEmpty()) {
            val fecha = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.forLanguageTag("es-CL"))
            val adaptador = object : ArrayAdapter<MedicionPulso>(
                this, android.R.layout.simple_list_item_2, mediciones
            ) {
                override fun getView(posicion: Int, reutilizada: View?, padre: ViewGroup): View {
                    val fila = reutilizada ?: layoutInflater.inflate(android.R.layout.simple_list_item_2, padre, false)
                    val medicion = checkNotNull(getItem(posicion))
                    fila.findViewById<TextView>(android.R.id.text1).text = "${medicion.bpm} BPM"
                    fila.findViewById<TextView>(android.R.id.text2).text =
                        listOf(fecha.format(Date(medicion.fecha)), medicion.estado?.descripcion ?: "Sin umbral registrado")
                            .joinToString(" · ")
                    return fila
                }
            }
            val alto = minOf(dp(360), resources.displayMetrics.heightPixels / 2)
            contenido.addView(ListView(this).apply { adapter = adaptador }, LinearLayout.LayoutParams(-1, alto))
        }
        AlertDialog.Builder(this)
            .setTitle("Historial de pulsaciones")
            .setView(contenido)
            .setPositiveButton("Volver al monitor", null)
            .create().apply {
                window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                show()
            }
    }

    private fun mostrarLlamadaEmergencia(usuario: Usuario) {
        val preferencias = getSharedPreferences("contactos_emergencia", MODE_PRIVATE)
        val clave = usuario.numero.toString()
        val contacto = campo("Número del contacto de emergencia").apply {
            inputType = InputType.TYPE_CLASS_PHONE
            setText(preferencias.getString(clave, "").orEmpty())
        }
        val estado = texto("")
        boton("Llamar al contacto de emergencia") {
            val numero = contacto.text.toString().filterNot { it.isWhitespace() || it in "-()" }
            if (!numero.matches(Regex("[+]?[0-9]{3,15}"))) {
                estado.text = "Ingresa un número válido para llamar."
                return@boton
            }
            preferencias.edit().putString(clave, numero).apply()
            estado.text = "Contacto guardado en este teléfono."
            try {
                startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", numero, null)))
            } catch (_: ActivityNotFoundException) {
                estado.text = "Este dispositivo no tiene un marcador telefónico."
            }
        }
    }

    private fun mostrarCompartir(usuario: Usuario) {
        menu("Cuenta Firebase") {
            texto("CardioMonitor ${BuildConfig.VERSION_NAME} · Firebase local ${BuildConfig.FIREBASE_LOCAL_HOST}")
            estadoCompartir = texto("Firebase: sin sesión")
            val correo = campo("Correo de Firebase")
            val clave = campo("Contraseña de Firebase", true)
            boton("Crear cuenta Firebase") {
                modelo.autenticarFirebase(correo.text.toString(), clave.text.toString(), true)
                clave.text.clear()
            }
            boton("Iniciar sesión en Firebase") {
                modelo.autenticarFirebase(correo.text.toString(), clave.text.toString(), false)
                clave.text.clear()
            }
            boton("Cerrar sesión de Firebase") { modelo.cerrarSesionFirebase() }
        }
        if (usuario.rol == "usuario") {
            menu("Vincular con un monitor") {
                texto("Versión ${BuildConfig.VERSION_NAME}")
                texto("Envía el código al monitor. Vence en 10 minutos y solo se puede usar una vez.")
                boton("Generar código") {
                    ViewCompat.getWindowInsetsController(caja)?.hide(WindowInsetsCompat.Type.ime())
                    modelo.crearCodigoVinculacion()
                }
                estadoVinculacion = texto("").apply { visibility = View.GONE }
                codigoGenerado = texto("").apply {
                    setTextIsSelectable(true)
                    visibility = View.GONE
                }
                copiarCodigo = boton("Copiar código") {
                    val codigo = modelo.estado.value.codigoVinculacion
                    if (codigo.isNotEmpty()) {
                        val clip = ClipData.newPlainText("Código de vinculación", codigo)
                        clip.description.extras = PersistableBundle().apply {
                            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                        }
                        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
                        modelo.avisar("Código copiado.")
                    }
                }.apply { visibility = View.GONE }
            }
        } else {
            menu("Vincular un usuario") {
                val nombre = campo("Nombre para identificar al usuario")
                val codigo = campo("Código de vinculación (16 caracteres)")
                boton("Pegar código") {
                    val clip = getSystemService(ClipboardManager::class.java)?.primaryClip
                    val copiado = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()
                    if (copiado.isBlank()) modelo.avisar("No hay un código copiado.")
                    else {
                        codigo.setText(normalizarCodigoVinculacion(copiado))
                        codigo.setSelection(codigo.length())
                    }
                }
                estadoVinculacion = texto("").apply { visibility = View.GONE }
                boton("Vincular usuario") {
                    modelo.aceptarCodigoVinculacion(codigo.text.toString(), nombre.text.toString()) {
                        codigo.text.clear()
                        nombre.text.clear()
                    }
                }
            }
        }
    }

    private fun mostrarEstadoCompartido(estado: EstadoPantalla) {
        estadoCompartir?.text = if (estado.firebaseUid == null) "Firebase: sin sesión" else "Firebase: conectado"
        estadoVinculacion?.apply {
            text = estado.estadoVinculacion
            visibility = if (estado.estadoVinculacion.isEmpty()) View.GONE else View.VISIBLE
        }
        val tieneCodigo = estado.codigoVinculacion.isNotEmpty()
        codigoGenerado?.apply {
            val nuevo = text.toString() != estado.codigoVinculacion
            if (nuevo) text = estado.codigoVinculacion
            visibility = if (tieneCodigo) View.VISIBLE else View.GONE
            if (nuevo && tieneCodigo && isShown) {
                post { requestRectangleOnScreen(Rect(0, 0, width, height), true) }
            }
        }
        copiarCodigo?.visibility = if (tieneCodigo) View.VISIBLE else View.GONE
        val lista = listaVinculados ?: return
        if (vinculadosVisibles != estado.usuariosVinculados || lista.childCount == 0) {
            lista.removeAllViews()
            detalleVinculados.clear()
            vinculadosVisibles = estado.usuariosVinculados
            for (vinculado in vinculadosVisibles) {
                val cuerpo = cuerpoMenu(vinculado.nombre, lista)
                detalleVinculados[vinculado.uid] = TextView(this).apply {
                    setPadding(0, dp(8), 0, dp(8))
                    cuerpo.addView(this)
                }
            }
        }
        if (vinculadosVisibles.isEmpty()) {
            val vacio = lista.getChildAt(0) as? TextView ?: TextView(this).also { lista.addView(it) }
            vacio.text = if (estado.firebaseUid == null) "Inicia sesión en Firebase para ver tus usuarios."
                else "Todavía no hay usuarios vinculados."
        }
        for ((uid, detalle) in detalleVinculados) {
            val eventos = estado.eventosPorUsuario[uid]
            val contenido = estado.erroresPorUsuario[uid] ?: when {
                eventos == null -> "Cargando mediciones y alertas…"
                eventos.isEmpty() -> "Aún no hay mediciones ni alertas compartidas."
                else -> eventos.joinToString("\n") { evento ->
                    val momento = if (evento.momento == 0L) "Reciente" else formatoEvento.format(Date(evento.momento))
                    "$momento · ${evento.texto}"
                }
            }
            if (detalle.text.toString() != contenido) detalle.text = contenido
        }
    }

    private fun mostrarAdministracion() {
        lista = texto("")
        val nombre = campo("Nombre de cuenta")
        val clave = campo("Contraseña nueva; vacía conserva la anterior", true)
        val selector = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, roles)
            setSelection(roles.indexOf("monitor"))
            contenedor.addView(this)
        }
        val activo = CheckBox(this).apply { text = "Cuenta habilitada"; isChecked = true; contenedor.addView(this) }
        boton("Cargar cuenta para editar") {
            val usuario = modelo.estado.value.usuarios.find { it.nombre == nombre.text.toString().trim().lowercase(Locale.ROOT) }
            if (usuario == null) modelo.avisar("No existe esa cuenta")
            else { selector.setSelection(roles.indexOf(usuario.rol)); activo.isChecked = usuario.activo; clave.text.clear() }
        }
        boton("Guardar cuenta y rol") {
            modelo.guardarUsuario(nombre.text.toString(), clave.text.toString(), selector.selectedItem.toString(), activo.isChecked)
            clave.text.clear()
        }
        boton("Eliminar cuenta") {
            val usuario = modelo.estado.value.usuarios.find { it.nombre == nombre.text.toString().trim().lowercase(Locale.ROOT) }
            if (usuario == null) modelo.avisar("No existe esa cuenta")
            else AlertDialog.Builder(this).setTitle("Eliminar ${usuario.nombre}")
                .setMessage("Se eliminará la cuenta de este teléfono. No modifica otros teléfonos ni revoca la clave del ESP.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Eliminar") { _, _ -> modelo.eliminarUsuario(usuario.numero) }.show()
        }
        texto("Para desbloquear otra cuenta, asígnale una contraseña nueva y guarda. Genera tu código de recuperación antes de cerrar sesión.")
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun elegirEquipoBluetooth(campo: EditText) {
        val adaptador = getSystemService(BluetoothManager::class.java)?.adapter
        if (adaptador?.isEnabled != true) {
            modelo.avisar("Activa Bluetooth y empareja el HC-05 en Ajustes de Android.")
            return
        }
        val equipos = adaptador.bondedDevices.sortedBy { it.name ?: it.address }
        if (equipos.isEmpty()) {
            modelo.avisar("Empareja el HC-05 primero en Ajustes de Android.")
            return
        }
        val opciones = equipos.map { "${it.name ?: "Dispositivo"} · ${it.address}" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Dispositivos Bluetooth emparejados")
            .setItems(opciones) { _, indice -> campo.setText(equipos[indice].address) }
            .show()
    }

    private fun mostrarAccesoEsp() {
        texto("Las credenciales deben existir previamente en un firmware con autenticación.")
        val destino = campo("Nombre de la cuenta local")
        val ip = campo("Dirección Bluetooth o IPv4 del ESP")
        boton("Elegir HC-05 emparejado") { conPermisoBluetooth { elegirEquipoBluetooth(ip) } }
        val usuarioEsp = campo("Usuario del ESP")
        val token = campo("Token del ESP: 64 caracteres hexadecimales", true)
        boton("Guardar conexión sin probar") {
            modelo.guardarEquipo(destino.text.toString(), ip.text.toString().trim(), usuarioEsp.text.toString().trim(), token.text.toString().trim())
            token.text.clear()
        }
    }

    private fun mostrarDatos(estado: EstadoPantalla) {
        val datos = estado.datos?.takeIf { estado.conectado }
        val bpm = datos?.takeIf { it.getBoolean("signal") }?.getInt("bpm")?.takeIf { it > 0 }
        val clasificacion = if (datos != null && bpm != null) estadoPulso(datos, bpm) else null
        valorPulso?.text = if (bpm != null) "$bpm BPM" else "— BPM"
        estadoSenal?.text = when {
            datos == null -> "ESP desconectado"
            bpm == null -> "Sin señal de pulso válida"
            clasificacion != null -> clasificacion.descripcion
            else -> "Señal de pulso detectada"
        }
        indicadorSenal?.setColor(when {
            bpm == null -> Color.GRAY
            clasificacion == EstadoPulso.ALTO || clasificacion == EstadoPulso.BAJO -> 0xFFD04545.toInt()
            else -> 0xFF279568.toInt()
        })
        val salida = informe ?: return
        if (datos == null) {
            salida.text = ""
            return
        }
        val lineas = mutableListOf("ESP conectado")
        val alerta = datos.optJSONObject("alert")
        if (alerta == null) lineas.add("Sin alertas desde el arranque")
        else {
            val segundos = ((datos.getLong("uptime") - alerta.getLong("uptime")) and 0xffffffffL) / 1000
            lineas.add("Última alerta: ${alerta.getString("kind")} · hace ${segundos}s")
            lineas.add(if (alerta.has("lat")) "${alerta.getDouble("lat")}, ${alerta.getDouble("lon")} (±${alerta.getDouble("accuracy")} m)" else "Sin ubicación")
        }
        if (estado.usuario?.rol == "administrador") {
            lineas.add("ADC: ${datos.optInt("raw")} · amplitud: ${datos.optInt("amplitude")}")
            lineas.add("Umbrales: ${datos.optInt("low")}–${datos.optInt("high")}")
        }
        salida.text = lineas.joinToString("\n")
    }
}
