package com.example.monitorcardiaco

import android.Manifest
import android.app.AlertDialog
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
    private var pantalla = ""
    private val botones = mutableListOf<Button>()

    private val permisoRed = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) modelo.conectar() else modelo.avisar("Concede acceso a la red local para consultar el ESP")
    }
    private val permisoUbicacion = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        modelo.enviarSos()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        modelo = ViewModelProvider(this)[Vista::class.java]
        val desplazamiento = ScrollView(this)
        caja = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }
        desplazamiento.addView(caja)
        ViewCompat.setOnApplyWindowInsetsListener(desplazamiento) { vista, bordes ->
            val espacio = bordes.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            vista.setPadding(espacio.left, espacio.top, espacio.right, espacio.bottom)
            bordes
        }
        setContentView(desplazamiento)
        mensaje = texto("Abriendo cuentas…")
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
                        when (nueva) {
                            "cargando" -> mensaje = texto("Abriendo cuentas…")
                            "registro" -> mostrarRegistro()
                            "ingreso" -> mostrarIngreso()
                            else -> mostrarUsuario(checkNotNull(estado.usuario))
                        }
                    }
                    mensaje.text = listOf(estado.mensaje, estado.errorConexion).filter { it.isNotEmpty() }.joinToString("\n")
                    botones.forEach { it.isEnabled = !estado.ocupado }
                    lista?.text = estado.usuarios.joinToString("\n") {
                        "${it.nombre} · ${it.rol} · ${if (it.activo) "habilitado" else "deshabilitado"}"
                    }
                    estadoCompartir?.text = buildList {
                        add(if (estado.firebaseUid == null) "Firebase: sin sesión" else "Firebase: conectado")
                        if (estado.codigoVinculacion.isNotEmpty()) add("Código (10 minutos, un uso): ${estado.codigoVinculacion}")
                        if (estado.eventosCompartidos.isNotEmpty()) {
                            add("Datos y alertas compartidos:")
                            addAll(estado.eventosCompartidos.map { evento ->
                                val momento = if (evento.momento == 0L) "reciente" else
                                    java.text.DateFormat.getDateTimeInstance().format(java.util.Date(evento.momento))
                                "$momento · ${evento.texto}"
                            })
                        }
                        if (estado.errorCompartir.isNotEmpty()) add(estado.errorCompartir)
                    }.joinToString("\n")
                    mostrarDatos(estado)
                }
            }
        }
    }

    override fun onStart() { super.onStart(); modelo.empezarConsulta() }
    override fun onStop() { modelo.detenerConsulta(); super.onStop() }

    private fun texto(contenido: String, tamano: Float = 16f) = TextView(this).apply {
        text = contenido; textSize = tamano; setPadding(0, 12, 0, 12); caja.addView(this)
    }

    private fun campo(titulo: String, clave: Boolean = false) = EditText(this).apply {
        hint = titulo; isSingleLine = true
        inputType = if (clave) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        // No guardar contraseñas en el estado de restauración de la Activity.
        isSaveEnabled = false
        caja.addView(this)
    }

    private fun boton(titulo: String, accion: () -> Unit) = Button(this).apply {
        text = titulo; setOnClickListener { accion() }; caja.addView(this); botones.add(this)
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
        if (usuario.rol == "administrador") mostrarAdministracion()
        mostrarTarjetaPulso()
        if (usuario.rol == "monitoreado") {
            boton("Ver historial") { modelo.abrirHistorial(::mostrarHistorial) }
        }
        texto("Conexión con el equipo", 20f)
        texto("Es independiente del inicio de sesión. Requiere configurar credenciales del ESP y un firmware compatible.")
        boton("Conectar / probar ESP") {
            if (Build.VERSION.SDK_INT >= 37 && checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") != PackageManager.PERMISSION_GRANTED)
                permisoRed.launch("android.permission.ACCESS_LOCAL_NETWORK")
            else modelo.conectar()
        }
        boton("Desconectar ESP") { modelo.desconectar() }
        informe = texto("")
        if (usuario.rol == "monitoreado") {
            boton("Enviar SOS") {
                permisoUbicacion.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
            texto("SOS se envía aun sin ubicación si el ESP está accesible. Publicación no significa atención del familiar.")
        }
        if (usuario.rol == "familiar") texto("Mantén esta pantalla abierta para consultar alertas cada 2 segundos. No hay recepción garantizada en segundo plano.")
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
        if (usuario.rol == "monitoreado" || usuario.rol == "familiar") mostrarCompartir(usuario)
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
        caja.addView(tarjeta, LinearLayout.LayoutParams(-1, -2))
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

    private fun mostrarCompartir(usuario: Usuario) {
        texto("Compartir datos cifrados con Firebase", 20f)
        texto("Usa una cuenta Firebase por persona. Las cuentas locales de esta app no se comparten entre teléfonos.")
        val correo = campo("Correo de Firebase")
        val claveFirebase = campo("Contraseña de Firebase", true)
        boton("Crear cuenta Firebase") {
            modelo.autenticarFirebase(correo.text.toString(), claveFirebase.text.toString(), true)
            claveFirebase.text.clear()
        }
        boton("Iniciar sesión en Firebase") {
            modelo.autenticarFirebase(correo.text.toString(), claveFirebase.text.toString(), false)
            claveFirebase.text.clear()
        }
        boton("Cerrar sesión de Firebase") { modelo.cerrarSesionFirebase() }
        estadoCompartir = texto("Firebase: sin sesión")
        if (usuario.rol == "monitoreado") {
            texto("Genera un código y compártelo directamente con el familiar. No lo publiques.")
            boton("Generar código para familiar") { modelo.crearCodigoVinculacion() }
            texto("Las mediciones se comparten cifradas cada 10 segundos; el SOS se comparte después de enviarlo al ESP.")
        } else {
            val codigo = campo("Código de 16 caracteres del monitoreado")
            boton("Vincular con monitoreado") {
                modelo.aceptarCodigoVinculacion(codigo.text.toString())
                codigo.text.clear()
            }
            texto("Los datos recibidos se descifran en este teléfono. Mantén esta pantalla abierta para ver eventos nuevos.")
        }
    }

    private fun mostrarAdministracion() {
        texto("Cuentas de este teléfono", 20f)
        lista = texto("")
        val nombre = campo("Nombre de cuenta")
        val clave = campo("Contraseña nueva; vacía conserva la anterior", true)
        val selector = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, roles)
            setSelection(roles.indexOf("familiar"))
            caja.addView(this)
        }
        val activo = CheckBox(this).apply { text = "Cuenta habilitada"; isChecked = true; caja.addView(this) }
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
        texto("Configurar acceso al ESP para una cuenta", 20f)
        texto("Las credenciales deben existir previamente en un firmware con autenticación. El firmware del informe aún no las admite.")
        val destino = campo("Nombre de la cuenta local")
        val ip = campo("IPv4 privada del ESP")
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
