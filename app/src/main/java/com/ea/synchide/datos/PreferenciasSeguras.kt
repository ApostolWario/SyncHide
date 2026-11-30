package com.ea.synchide.datos

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

/**
 * Almacena la configuración de la app, identidad local del dispositivo,
 * cifrado con Android Keystore (AES-GCM) para claves compartidas entre dispositivos
 * y hash salado (PBKDF2WithHmacSHA256) para el PIN de acceso.
 */
class PreferenciasSeguras(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(NOMBRE_PREFS, Context.MODE_PRIVATE)

    // --- Identidad del dispositivo en red local Wi-Fi ---

    val idDispositivoLocal: String
        get() {
            val existente = prefs.getString(CLAVE_ID_DISPOSITIVO, null)
            if (!existente.isNullOrBlank()) return existente
            val nuevo = UUID.randomUUID().toString().replace("-", "").take(16)
            prefs.edit().putString(CLAVE_ID_DISPOSITIVO, nuevo).apply()
            return nuevo
        }

    var nombreDispositivoLocal: String
        get() {
            val guardado = prefs.getString(CLAVE_NOMBRE_DISPOSITIVO, null)
            if (!guardado.isNullOrBlank()) return guardado
            val modelo = Build.MODEL?.trim().orEmpty().ifEmpty { "Dispositivo Android" }
            return modelo
        }
        set(value) = prefs.edit()
            .putString(CLAVE_NOMBRE_DISPOSITIVO, value.trim().ifEmpty { Build.MODEL ?: "SyncHide" })
            .apply()

    var puertoServidorLan: Int
        get() = prefs.getInt(CLAVE_PUERTO_LAN, PUERTO_DEFECTO_LAN)
        set(value) = prefs.edit().putInt(CLAVE_PUERTO_LAN, value.coerceIn(1024, 65535)).apply()

    var receptorWifiActivo: Boolean
        get() = prefs.getBoolean(CLAVE_RECEPTOR_WIFI, true)
        set(value) = prefs.edit().putBoolean(CLAVE_RECEPTOR_WIFI, value).apply()

    var rolLocal: RolLocal
        get() = RolLocal.desdeCodigo(prefs.getString(CLAVE_ROL_LOCAL, null))
        set(value) = prefs.edit().putString(CLAVE_ROL_LOCAL, value.codigo).apply()

    fun tieneRolDefinido(): Boolean = rolLocal != RolLocal.NO_DEFINIDO

    var uriCarpetaRecepcion: String
        get() = prefs.getString(CLAVE_URI_RECEPCION, "") ?: ""
        set(value) = prefs.edit().putString(CLAVE_URI_RECEPCION, value).apply()

    var nombreCarpetaRecepcion: String
        get() = prefs.getString(CLAVE_NOMBRE_RECEPCION, "/storage/emulated/0/<nombre_cliente>/")
            ?: "/storage/emulated/0/<nombre_cliente>/"
        set(value) = prefs.edit().putString(CLAVE_NOMBRE_RECEPCION, value).apply()

    // --- PIN y seguridad ---

    fun tienePinConfigurado(): Boolean = !prefs.getString(CLAVE_PIN_HASH, null).isNullOrEmpty()

    fun guardarPin(pin: String) {
        val sal = ByteArray(16)
        SecureRandom().nextBytes(sal)
        val hash = derivarHashPin(pin, sal)
        prefs.edit()
            .putString(CLAVE_PIN_SAL, Base64.encodeToString(sal, Base64.NO_WRAP))
            .putString(CLAVE_PIN_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
            .putInt(CLAVE_INTENTOS_FALLIDOS, 0)
            .putLong(CLAVE_BLOQUEO_HASTA, 0L)
            .apply()
    }

    fun eliminarPin() {
        prefs.edit()
            .remove(CLAVE_PIN_SAL)
            .remove(CLAVE_PIN_HASH)
            .putInt(CLAVE_INTENTOS_FALLIDOS, 0)
            .putLong(CLAVE_BLOQUEO_HASTA, 0L)
            .apply()
    }

    fun verificarPin(pin: String): Boolean {
        val salStr = prefs.getString(CLAVE_PIN_SAL, null) ?: return false
        val hashStr = prefs.getString(CLAVE_PIN_HASH, null) ?: return false
        val sal = Base64.decode(salStr, Base64.NO_WRAP)
        val esperado = Base64.decode(hashStr, Base64.NO_WRAP)
        val calculado = derivarHashPin(pin, sal)
        val coincide = MessageDigest.isEqual(esperado, calculado)
        if (coincide) {
            prefs.edit()
                .putInt(CLAVE_INTENTOS_FALLIDOS, 0)
                .putLong(CLAVE_BLOQUEO_HASTA, 0L)
                .apply()
        } else {
            val fallos = prefs.getInt(CLAVE_INTENTOS_FALLIDOS, 0) + 1
            val editor = prefs.edit().putInt(CLAVE_INTENTOS_FALLIDOS, fallos)
            if (fallos >= MAX_INTENTOS_FALLIDOS) {
                editor.putLong(CLAVE_BLOQUEO_HASTA, System.currentTimeMillis() + TIEMPO_BLOQUEO_MS)
                editor.putInt(CLAVE_INTENTOS_FALLIDOS, 0)
            }
            editor.apply()
        }
        return coincide
    }

    fun segundosBloqueoRestantes(): Long {
        val hasta = prefs.getLong(CLAVE_BLOQUEO_HASTA, 0L)
        val restante = hasta - System.currentTimeMillis()
        return if (restante > 0L) (restante + 999L) / 1000L else 0L
    }

    fun intentosFallidosActuales(): Int = prefs.getInt(CLAVE_INTENTOS_FALLIDOS, 0)

    var bloquearCapturas: Boolean
        get() = prefs.getBoolean(CLAVE_BLOQUEAR_CAPTURAS, false)
        set(value) = prefs.edit().putBoolean(CLAVE_BLOQUEAR_CAPTURAS, value).apply()

    var camuflajeDiagnostico: Boolean
        get() = prefs.getBoolean(CLAVE_CAMUFLAJE_DIAGNOSTICO, false)
        set(value) = prefs.edit().putBoolean(CLAVE_CAMUFLAJE_DIAGNOSTICO, value).apply()

    var estiloWidget: EstiloWidget
        get() = EstiloWidget.desdeCodigo(prefs.getString(CLAVE_ESTILO_WIDGET, null))
        set(value) = prefs.edit().putString(CLAVE_ESTILO_WIDGET, value.codigo).apply()

    var tituloDiscretoWidget: String
        get() = prefs.getString(CLAVE_TITULO_WIDGET, "Notas rápidas") ?: "Notas rápidas"
        set(value) = prefs.edit().putString(CLAVE_TITULO_WIDGET, value).apply()

    // --- Detección en caliente y programación ---

    var monitorCalienteActivo: Boolean
        get() = prefs.getBoolean(CLAVE_MONITOR_CALIENTE, false)
        set(value) = prefs.edit().putBoolean(CLAVE_MONITOR_CALIENTE, value).apply()

    var programacionActiva: Boolean
        get() = prefs.getBoolean(CLAVE_PROGRAMACION_ACTIVA, false)
        set(value) = prefs.edit().putBoolean(CLAVE_PROGRAMACION_ACTIVA, value).apply()

    var modoProgramacion: ModoProgramacion
        get() = ModoProgramacion.desdeCodigo(prefs.getString(CLAVE_MODO_PROGRAMACION, null))
        set(value) = prefs.edit().putString(CLAVE_MODO_PROGRAMACION, value.codigo).apply()

    var intervaloMinutos: Int
        get() = prefs.getInt(CLAVE_INTERVALO_MIN, 60)
        set(value) = prefs.edit().putInt(CLAVE_INTERVALO_MIN, value.coerceAtLeast(5)).apply()

    var horaDiaria: Int
        get() = prefs.getInt(CLAVE_HORA_DIARIA, 3)
        set(value) = prefs.edit().putInt(CLAVE_HORA_DIARIA, value.coerceIn(0, 23)).apply()

    var minutoDiario: Int
        get() = prefs.getInt(CLAVE_MINUTO_DIARIO, 0)
        set(value) = prefs.edit().putInt(CLAVE_MINUTO_DIARIO, value.coerceIn(0, 59)).apply()

    var soloWifi: Boolean
        get() = prefs.getBoolean(CLAVE_SOLO_WIFI, true)
        set(value) = prefs.edit().putBoolean(CLAVE_SOLO_WIFI, value).apply()

    var soloCargando: Boolean
        get() = prefs.getBoolean(CLAVE_SOLO_CARGANDO, false)
        set(value) = prefs.edit().putBoolean(CLAVE_SOLO_CARGANDO, value).apply()

    var iniciarConSistema: Boolean
        get() = prefs.getBoolean(CLAVE_INICIAR_SISTEMA, true)
        set(value) = prefs.edit().putBoolean(CLAVE_INICIAR_SISTEMA, value).apply()

    var ultimaSyncGlobal: Long
        get() = prefs.getLong(CLAVE_ULTIMA_SYNC_GLOBAL, 0L)
        set(value) = prefs.edit().putLong(CLAVE_ULTIMA_SYNC_GLOBAL, value).apply()

    var ultimoResumenGlobal: String
        get() = prefs.getString(CLAVE_ULTIMO_RESUMEN, "Sin sincronizaciones todavía") ?: ""
        set(value) = prefs.edit().putString(CLAVE_ULTIMO_RESUMEN, value).apply()

    // --- Exclusiones de sincronización (comodines y directorios) ---

    var patronesExcluidos: String
        get() = prefs.getString(CLAVE_PATRONES_EXCLUIDOS, "") ?: ""
        set(value) = prefs.edit().putString(CLAVE_PATRONES_EXCLUIDOS, value.trim()).apply()

    var directoriosExcluidos: String
        get() = prefs.getString(CLAVE_DIRECTORIOS_EXCLUIDOS, "") ?: ""
        set(value) = prefs.edit().putString(CLAVE_DIRECTORIOS_EXCLUIDOS, value.trim()).apply()

    // --- Cifrado con Android Keystore ---

    fun cifrarSecreto(plano: String): String {
        val clave = obtenerClaveSecreta()
            ?: return "b64:" + Base64.encodeToString(plano.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, clave)
            val iv = cipher.iv
            val cifrado = cipher.doFinal(plano.toByteArray(Charsets.UTF_8))
            val combinado = ByteArray(iv.size + cifrado.size)
            System.arraycopy(iv, 0, combinado, 0, iv.size)
            System.arraycopy(cifrado, 0, combinado, iv.size, cifrado.size)
            "gcm:" + Base64.encodeToString(combinado, Base64.NO_WRAP)
        } catch (_: Exception) {
            "b64:" + Base64.encodeToString(plano.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        }
    }

    fun descifrarSecreto(almacenado: String?): String? {
        if (almacenado.isNullOrEmpty()) return null
        return try {
            when {
                almacenado.startsWith("gcm:") -> {
                    val clave = obtenerClaveSecreta() ?: return null
                    val datos = Base64.decode(almacenado.removePrefix("gcm:"), Base64.NO_WRAP)
                    if (datos.size <= 12) return null
                    val iv = datos.copyOfRange(0, 12)
                    val cifrado = datos.copyOfRange(12, datos.size)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, clave, GCMParameterSpec(128, iv))
                    String(cipher.doFinal(cifrado), Charsets.UTF_8)
                }
                almacenado.startsWith("b64:") -> {
                    String(Base64.decode(almacenado.removePrefix("b64:"), Base64.NO_WRAP), Charsets.UTF_8)
                }
                else -> almacenado
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun derivarHashPin(pin: String, sal: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), sal, 65536, 256)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun obtenerClaveSecreta(): SecretKey? {
        return try {
            val ks = KeyStore.getInstance(KEYSTORE_ANDROID).apply { load(null) }
            val existente = ks.getKey(ALIAS_CLAVE, null) as? SecretKey
            if (existente != null) return existente

            val generador = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_ANDROID)
            val spec = KeyGenParameterSpec.Builder(
                ALIAS_CLAVE,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            generador.init(spec)
            generador.generateKey()
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val NOMBRE_PREFS = "synchide_prefs_seguras"
        private const val KEYSTORE_ANDROID = "AndroidKeyStore"
        private const val ALIAS_CLAVE = "synchide_aes_gcm_key"

        const val PUERTO_DEFECTO_LAN = 45820
        const val PUERTO_DESCUBRIMIENTO_UDP = 45821
        const val MAX_INTENTOS_FALLIDOS = 5
        private const val TIEMPO_BLOQUEO_MS = 30_000L

        private const val CLAVE_ID_DISPOSITIVO = "lan_id_dispositivo"
        private const val CLAVE_NOMBRE_DISPOSITIVO = "lan_nombre_dispositivo"
        private const val CLAVE_PUERTO_LAN = "lan_puerto_servidor"
        private const val CLAVE_RECEPTOR_WIFI = "lan_receptor_activo"
        private const val CLAVE_ROL_LOCAL = "rol_local_dispositivo"
        private const val CLAVE_URI_RECEPCION = "lan_uri_recepcion"
        private const val CLAVE_NOMBRE_RECEPCION = "lan_nombre_recepcion"

        private const val CLAVE_PIN_SAL = "pin_sal"
        private const val CLAVE_PIN_HASH = "pin_hash"
        private const val CLAVE_INTENTOS_FALLIDOS = "pin_fallos"
        private const val CLAVE_BLOQUEO_HASTA = "pin_bloqueo_hasta"
        private const val CLAVE_BLOQUEAR_CAPTURAS = "bloquear_capturas"
        private const val CLAVE_CAMUFLAJE_DIAGNOSTICO = "camuflaje_diagnostico"
        private const val CLAVE_ESTILO_WIDGET = "estilo_widget"
        private const val CLAVE_TITULO_WIDGET = "titulo_widget"

        private const val CLAVE_MONITOR_CALIENTE = "monitor_caliente_activo"
        private const val CLAVE_PROGRAMACION_ACTIVA = "programacion_activa"
        private const val CLAVE_MODO_PROGRAMACION = "modo_programacion"
        private const val CLAVE_INTERVALO_MIN = "intervalo_minutos"
        private const val CLAVE_HORA_DIARIA = "hora_diaria"
        private const val CLAVE_MINUTO_DIARIO = "minuto_diario"
        private const val CLAVE_SOLO_WIFI = "solo_wifi"
        private const val CLAVE_SOLO_CARGANDO = "solo_cargando"
        private const val CLAVE_INICIAR_SISTEMA = "iniciar_con_sistema"
        private const val CLAVE_ULTIMA_SYNC_GLOBAL = "ultima_sync_global"
        private const val CLAVE_ULTIMO_RESUMEN = "ultimo_resumen_global"
        private const val CLAVE_PATRONES_EXCLUIDOS = "patrones_excluidos"
        private const val CLAVE_DIRECTORIOS_EXCLUIDOS = "directorios_excluidos"
    }
}

/**
 * Estado en memoria del desbloqueo de sesión por PIN.
 */
object SesionBloqueo {
    private const val VENTANA_GRACIA_MS = 120_000L

    @Volatile
    private var desbloqueada: Boolean = false

    @Volatile
    private var ultimoToqueMs: Long = 0L

    @Volatile
    private var flujoExternoActivo: Boolean = false

    fun marcarDesbloqueada() {
        desbloqueada = true
        ultimoToqueMs = System.currentTimeMillis()
        flujoExternoActivo = false
    }

    fun registrarActividad() {
        if (desbloqueada) {
            ultimoToqueMs = System.currentTimeMillis()
        }
    }

    fun iniciarFlujoExterno() {
        flujoExternoActivo = true
        ultimoToqueMs = System.currentTimeMillis()
    }

    fun finalizarFlujoExterno() {
        flujoExternoActivo = false
        ultimoToqueMs = System.currentTimeMillis()
    }

    fun estaEnFlujoExterno(): Boolean = flujoExternoActivo

    fun bloquearAhora() {
        desbloqueada = false
        flujoExternoActivo = false
        ultimoToqueMs = 0L
    }

    fun estaDesbloqueada(): Boolean {
        if (!desbloqueada) return false
        if (flujoExternoActivo) return true
        val transcurrido = System.currentTimeMillis() - ultimoToqueMs
        if (transcurrido > VENTANA_GRACIA_MS) {
            desbloqueada = false
            return false
        }
        return true
    }
}
