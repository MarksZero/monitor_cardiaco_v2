package com.example.monitorcardiaco

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteOpenHelper
import android.util.Base64
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

data class Usuario(val numero: Long, val nombre: String, val rol: String, val activo: Boolean)

val roles = listOf("administrador", "usuario", "monitor")
fun rolDelEquipo(rol: String) = when (rol) {
    "administrador" -> "admin"
    "usuario" -> "patient"
    "monitor" -> "family"
    else -> error("Rol desconocido")
}

class BaseDatos(contexto: Context, archivo: String = "cuentas.db") : SQLiteOpenHelper(contexto, archivo, null, 4,
    DatabaseErrorHandler { throw SQLiteDatabaseCorruptException("Base dañada. No se borraron las cuentas; requiere recuperación.") }) {
    override fun onCreate(base: SQLiteDatabase) {
        crearTablaUsuarios(base)
    }

    private fun crearTablaUsuarios(base: SQLiteDatabase) {
        base.execSQL("""CREATE TABLE usuarios (
            numero INTEGER PRIMARY KEY AUTOINCREMENT,
            nombre TEXT NOT NULL UNIQUE,
            rol TEXT NOT NULL CHECK(rol IN ('administrador','usuario','monitor')),
            activo INTEGER NOT NULL CHECK(activo IN (0,1)),
            sal TEXT NOT NULL, resumen TEXT NOT NULL, vueltas INTEGER NOT NULL,
            equipo TEXT,
            fallos INTEGER NOT NULL DEFAULT 0 CHECK(fallos BETWEEN 0 AND 3),
            recuperacion TEXT)""")
    }

    override fun onUpgrade(base: SQLiteDatabase, anterior: Int, nueva: Int) {
        check(anterior in 1..3 && nueva == 4) {
            "Falta definir la migración de la base de datos. No se borraron las cuentas."
        }
        if (anterior < 3) {
            base.execSQL("ALTER TABLE usuarios ADD COLUMN fallos INTEGER NOT NULL DEFAULT 0 CHECK(fallos BETWEEN 0 AND 3)")
            base.execSQL("ALTER TABLE usuarios ADD COLUMN recuperacion TEXT")
            base.execSQL("DROP TABLE intentos")
        }
        base.execSQL("ALTER TABLE usuarios RENAME TO usuarios_anteriores")
        crearTablaUsuarios(base)
        base.execSQL("""
            INSERT INTO usuarios (numero,nombre,rol,activo,sal,resumen,vueltas,equipo,fallos,recuperacion)
            SELECT numero,nombre,
                CASE rol WHEN 'monitoreado' THEN 'usuario' WHEN 'familiar' THEN 'monitor' ELSE rol END,
                activo,sal,resumen,vueltas,equipo,fallos,recuperacion
            FROM usuarios_anteriores
        """.trimIndent())
        // Los archivos cifrados se identifican por número de cuenta. No reutilizar IDs eliminados.
        base.execSQL("""
            INSERT INTO sqlite_sequence (name,seq)
            SELECT 'usuarios', 0 WHERE NOT EXISTS (SELECT 1 FROM sqlite_sequence WHERE name='usuarios')
        """.trimIndent())
        base.execSQL("""
            UPDATE sqlite_sequence
            SET seq=MAX(seq, COALESCE((SELECT seq FROM sqlite_sequence WHERE name='usuarios_anteriores'), 0))
            WHERE name='usuarios'
        """.trimIndent())
        base.execSQL("DROP TABLE usuarios_anteriores")
    }

    @Synchronized
    fun hayCuentas(): Boolean = readableDatabase.rawQuery("SELECT 1 FROM usuarios LIMIT 1", null).use { it.moveToFirst() }

    private fun nombreValido(nombre: String): String {
        val limpio = nombre.trim().lowercase(Locale.ROOT)
        require(limpio.matches(Regex("[a-z0-9_-]{1,24}"))) { "Nombre: 1 a 24 letras, números, guion o guion bajo" }
        return limpio
    }

    private fun leerUsuario(fila: Cursor) = Usuario(fila.getLong(0), fila.getString(1), fila.getString(2), fila.getInt(3) == 1)

    private fun buscar(numero: Long): Usuario? = readableDatabase.rawQuery(
        "SELECT numero,nombre,rol,activo FROM usuarios WHERE numero=?", arrayOf(numero.toString())
    ).use { if (it.moveToFirst()) leerUsuario(it) else null }

    fun comprobarUsuario(numero: Long): Usuario {
        val usuario = buscar(numero)
        check(usuario != null && usuario.activo) { "La cuenta ya no está habilitada" }
        return usuario
    }

    private fun comprobarAdmin(numero: Long) {
        check(comprobarUsuario(numero).rol == "administrador") { "Solo el administrador puede realizar esta operación" }
    }

    // Una transacción evita crear dos administradores iniciales por doble pulsación.
    @Synchronized
    fun crearAdministrador(nombre: String, clave: String) {
        val limpio = nombreValido(nombre)
        val resumen = Seguridad.crearResumen(clave)
        val base = writableDatabase
        base.beginTransaction()
        try {
            check(!hayCuentas()) { "Ya existe una instalación configurada. Inicia sesión." }
            base.insertOrThrow("usuarios", null, valores(limpio, "administrador", true, resumen))
            base.setTransactionSuccessful()
        } finally { base.endTransaction() }
    }

    private fun valores(nombre: String, rol: String, activo: Boolean, clave: ResumenClave?) = ContentValues().apply {
        put("nombre", nombre); put("rol", rol); put("activo", if (activo) 1 else 0)
        if (clave != null) ponerResumen(clave)
    }

    private fun ContentValues.ponerResumen(clave: ResumenClave) {
        put("sal", clave.sal)
        put("resumen", clave.resumen)
        put("vueltas", clave.vueltas)
    }

    @Synchronized
    fun entrar(nombre: String, clave: String): Usuario {
        val base = writableDatabase
        base.beginTransaction()
        try {
            val cuenta = base.rawQuery(
                "SELECT numero,nombre,rol,activo,sal,resumen,vueltas,fallos FROM usuarios WHERE nombre=?",
                arrayOf(nombre.trim().lowercase(Locale.ROOT))
            ).use { fila ->
                if (!fila.moveToFirst()) {
                    // Mantener el trabajo de derivación para nombres inexistentes.
                    Seguridad.comprobarClave(clave, "AAAAAAAAAAAAAAAAAAAAAA==",
                        "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", 600000)
                    error("Usuario o contraseña incorrectos, o cuenta deshabilitada")
                }
                val usuario = leerUsuario(fila)
                val fallos = fila.getInt(7)
                val correcta = Seguridad.comprobarClave(clave, fila.getString(4), fila.getString(5), fila.getInt(6))
                check(usuario.activo) { "Usuario o contraseña incorrectos, o cuenta deshabilitada" }
                Triple(usuario, fallos, correcta)
            }
            val (usuario, fallos, correcta) = cuenta
            check(fallos < 3) { "Cuenta bloqueada. Usa tu código de recuperación o contacta al administrador." }
            val nuevosFallos = if (correcta) 0 else fallos + 1
            base.update("usuarios", ContentValues().apply { put("fallos", nuevosFallos) },
                "numero=?", arrayOf(usuario.numero.toString()))
            // Confirmar el contador incluso cuando el inicio de sesión falla.
            base.setTransactionSuccessful()
            check(correcta) {
                if (nuevosFallos == 3) "Cuenta bloqueada. Usa tu código de recuperación o contacta al administrador."
                else "Usuario o contraseña incorrectos, o cuenta deshabilitada"
            }
            return usuario
        } finally {
            base.endTransaction()
        }
    }

    private fun resumenRecuperacion(codigo: String): String {
        val resumen = MessageDigest.getInstance("SHA-256").digest(codigo.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(resumen, Base64.NO_WRAP)
    }

    @Synchronized
    fun generarRecuperacion(numero: Long): String {
        comprobarUsuario(numero)
        val aleatorio = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val codigo = Base64.encodeToString(aleatorio, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val actualizado = writableDatabase.update("usuarios", ContentValues().apply {
            put("recuperacion", resumenRecuperacion(codigo))
        }, "numero=? AND activo=1 AND fallos<3", arrayOf(numero.toString()))
        check(actualizado == 1) { "No se pudo generar el código para esta cuenta" }
        return codigo
    }

    @Synchronized
    fun recuperarCuenta(nombre: String, codigo: String, claveNueva: String) {
        val limpio = nombreValido(nombre)
        val token = codigo.trim()
        require(token.matches(Regex("[A-Za-z0-9_-]{32}"))) { "Revisa el código de recuperación" }
        val resumenCodigo = resumenRecuperacion(token)
        val resumen = Seguridad.crearResumen(claveNueva)
        val actualizado = writableDatabase.update("usuarios", ContentValues().apply {
            ponerResumen(resumen)
            put("fallos", 0)
            putNull("recuperacion")
        }, "nombre=? AND activo=1 AND recuperacion=?", arrayOf(limpio, resumenCodigo))
        check(actualizado == 1) { "Código inválido, usado o cuenta deshabilitada" }
    }

    @Synchronized
    fun listar(administrador: Long): List<Usuario> {
        comprobarAdmin(administrador)
        val lista = mutableListOf<Usuario>()
        readableDatabase.rawQuery("SELECT numero,nombre,rol,activo FROM usuarios ORDER BY nombre", null).use {
            while (it.moveToNext()) lista.add(leerUsuario(it))
        }
        return lista
    }

    // Crear o editar por nombre. Contraseña vacía conserva la anterior al editar.
    @Synchronized
    fun guardar(administrador: Long, nombre: String, clave: String, rol: String, activo: Boolean) {
        comprobarAdmin(administrador)
        val limpio = nombreValido(nombre)
        require(rol in roles) { "Rol inválido" }
        var anterior: Usuario? = null
        readableDatabase.rawQuery("SELECT numero,nombre,rol,activo FROM usuarios WHERE nombre=?", arrayOf(limpio)).use {
            if (it.moveToFirst()) anterior = leerUsuario(it)
        }
        require(anterior?.numero != administrador) { "No puedes editar tu propia cuenta desde este formulario" }
        val resumen = if (clave.isNotEmpty()) Seguridad.crearResumen(clave) else null
        require(anterior != null || resumen != null) { "Escribe una contraseña para la cuenta nueva" }
        val datos = valores(limpio, rol, activo, resumen)
        val previa = anterior
        if (previa == null) writableDatabase.insertOrThrow("usuarios", null, datos)
        else {
            // Al cambiar permisos se retira el vínculo previo con el ESP.
            if (previa.rol != rol || !activo) datos.putNull("equipo")
            if (resumen != null) {
                datos.put("fallos", 0)
                datos.putNull("recuperacion")
            }
            writableDatabase.update("usuarios", datos, "numero=?", arrayOf(previa.numero.toString()))
        }
    }

    @Synchronized
    fun eliminar(administrador: Long, numero: Long) {
        comprobarAdmin(administrador)
        require(administrador != numero) { "No puedes eliminar tu propia cuenta" }
        writableDatabase.delete("usuarios", "numero=?", arrayOf(numero.toString()))
    }

    @Synchronized
    fun guardarEquipo(administrador: Long, nombre: String, ip: String, usuario: String, clave: String) {
        comprobarAdmin(administrador)
        require((ipLocalValida(ip) || macBluetoothValida(ip)) && usuario.matches(REGEX_NOMBRE) && clave.matches(REGEX_CLAVE)) { "Revisa la dirección Bluetooth o IP, el usuario ESP y el token de 64 caracteres" }
        val limpio = nombreValido(nombre)
        val numero = readableDatabase.rawQuery("SELECT numero FROM usuarios WHERE nombre=? AND activo=1", arrayOf(limpio)).use {
            check(it.moveToFirst()) { "No existe esa cuenta local activa" }
            it.getLong(0)
        }
        val texto = JSONObject().put("ip", ip).put("usuario", usuario).put("clave", clave).toString()
        val datos = ContentValues().apply { put("equipo", Seguridad.cifrar(texto, numero)) }
        writableDatabase.update("usuarios", datos, "numero=?", arrayOf(numero.toString()))
    }

    @Synchronized
    fun leerEquipo(numero: Long): Sesion {
        val usuario = comprobarUsuario(numero)
        val cifrado = readableDatabase.rawQuery("SELECT equipo FROM usuarios WHERE numero=?", arrayOf(numero.toString())).use {
            check(it.moveToFirst() && !it.isNull(0)) { "Esta cuenta no tiene conexión ESP configurada" }
            it.getString(0)
        }
        val datos = JSONObject(Seguridad.descifrar(cifrado, numero))
        return Sesion(datos.getString("ip"), datos.getString("usuario"), datos.getString("clave"), rolDelEquipo(usuario.rol))
    }
}
