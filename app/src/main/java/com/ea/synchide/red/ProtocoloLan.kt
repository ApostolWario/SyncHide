package com.ea.synchide.red

import com.ea.synchide.datos.DispositivoDescubierto
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap

/**
 * Utilidades de trama TCP, direcciones IP locales Wi-Fi y estado en memoria
 * del código temporal de vinculación y los dispositivos descubiertos en la LAN.
 */
object ProtocoloLan {

    private const val MAX_JSON_BYTES = 16 * 1024 * 1024

    fun escribirJson(salida: DataOutputStream, json: JSONObject) {
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        salida.writeInt(bytes.size)
        salida.write(bytes)
        salida.flush()
    }

    fun leerJson(entrada: DataInputStream): JSONObject {
        val len = entrada.readInt()
        require(len in 1..MAX_JSON_BYTES) { "Cabecera de red inválida ($len bytes)." }
        val bytes = ByteArray(len)
        entrada.readFully(bytes)
        return JSONObject(String(bytes, Charsets.UTF_8))
    }

    /**
     * Obtiene la dirección IPv4 local en Wi-Fi (priorizando interfaces wlan*).
     */
    fun obtenerIpLocalWifi(): String {
        var respaldo: String? = null
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "Sin Wi-Fi"
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val nombre = iface.name.lowercase()
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (nombre.startsWith("wlan") || nombre.startsWith("wifi") || nombre.startsWith("ap")) {
                            return ip
                        }
                        if (respaldo == null && !nombre.startsWith("rmnet") && !nombre.startsWith("ccmni")) {
                            respaldo = ip
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return respaldo ?: "Sin Wi-Fi"
    }

    /**
     * Sanitiza un segmento de ruta para impedir saltos de directorio (path traversal).
     */
    fun sanitizarSegmento(segmento: String): String {
        return segmento
            .replace("\\", "_")
            .replace("/", "_")
            .replace("\u0000", "")
            .replace("..", "_")
            .trim()
            .ifEmpty { "archivo" }
    }
}

/**
 * Administra el código temporal de 6 dígitos para aceptar vinculaciones entrantes
 * y la caché en memoria de dispositivos SyncHide detectados en la red Wi-Fi.
 */
object GestorVinculacion {

    private const val VIGENCIA_CODIGO_MS = 180_000L // 3 minutos
    private const val MAX_FALLOS_CODIGO = 5
    private const val VIGENCIA_PRESENCIA_CONECTADO_MS = 25_000L
    private const val VIGENCIA_PRESENCIA_DESCONECTADO_MS = 30_000L
    private const val VIGENCIA_DESCUBIERTO_EN_LINEA_MS = 30_000L

    private data class EstadoPresencia(
        val conectado: Boolean,
        val verificadoEnMs: Long
    )

    @Volatile
    private var codigoActivo: String? = null

    @Volatile
    private var expiraEnMs: Long = 0L

    @Volatile
    private var fallosActuales: Int = 0

    private val descubiertos = ConcurrentHashMap<String, DispositivoDescubierto>()
    private val presenciasVerificadas = ConcurrentHashMap<String, EstadoPresencia>()

    @Synchronized
    fun generarCodigoTemporal(): String {
        val nuevo = CriptoLan.generarCodigo6Digitos()
        codigoActivo = nuevo
        expiraEnMs = System.currentTimeMillis() + VIGENCIA_CODIGO_MS
        fallosActuales = 0
        return nuevo
    }

    @Synchronized
    fun cancelarCodigoTemporal() {
        codigoActivo = null
        expiraEnMs = 0L
        fallosActuales = 0
    }

    @Synchronized
    fun obtenerCodigoVigente(): Pair<String, Long>? {
        val codigo = codigoActivo ?: return null
        val restante = expiraEnMs - System.currentTimeMillis()
        if (restante <= 0L) {
            cancelarCodigoTemporal()
            return null
        }
        return codigo to (restante + 999L) / 1000L
    }

    @Synchronized
    fun registrarFalloVinculacion() {
        fallosActuales++
        if (fallosActuales >= MAX_FALLOS_CODIGO) {
            cancelarCodigoTemporal()
        }
    }

    @Synchronized
    fun consumirCodigoExitoso() {
        cancelarCodigoTemporal()
    }

    fun registrarDescubierto(dispositivo: DispositivoDescubierto) {
        descubiertos[dispositivo.idDispositivo] = dispositivo
    }

    fun limpiarDescubiertos() {
        descubiertos.clear()
    }

    fun listarDescubiertos(): List<DispositivoDescubierto> {
        val limite = System.currentTimeMillis() - 120_000L
        descubiertos.entries.removeIf { it.value.vistoEnMs < limite }
        return descubiertos.values.sortedByDescending { it.vistoEnMs }
    }

    fun registrarEstadoConexion(idDispositivo: String, conectado: Boolean) {
        if (idDispositivo.isBlank()) return
        presenciasVerificadas[idDispositivo] = EstadoPresencia(
            conectado = conectado,
            verificadoEnMs = System.currentTimeMillis()
        )
    }

    fun estaConectado(idDispositivo: String): Boolean {
        val ahora = System.currentTimeMillis()
        val presencia = presenciasVerificadas[idDispositivo]
        val desc = descubiertos[idDispositivo]

        if (presencia != null) {
            if (presencia.conectado && (ahora - presencia.verificadoEnMs) < VIGENCIA_PRESENCIA_CONECTADO_MS) {
                return true
            }
            if (!presencia.conectado && (ahora - presencia.verificadoEnMs) < VIGENCIA_PRESENCIA_DESCONECTADO_MS) {
                return desc != null &&
                    desc.vistoEnMs > presencia.verificadoEnMs &&
                    (ahora - desc.vistoEnMs) < VIGENCIA_DESCUBIERTO_EN_LINEA_MS
            }
        }
        return desc != null && (ahora - desc.vistoEnMs) < VIGENCIA_DESCUBIERTO_EN_LINEA_MS
    }

    fun estaEnLinea(idDispositivo: String): Boolean = estaConectado(idDispositivo)
}
