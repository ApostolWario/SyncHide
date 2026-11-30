package com.ea.synchide.red

import android.content.Context
import com.ea.synchide.datos.BaseDatosSync
import com.ea.synchide.datos.DispositivoConfianza
import com.ea.synchide.datos.PreferenciasSeguras
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Cliente TCP local para establecer la relación de confianza mediante código de 6 dígitos,
 * comprobar disponibilidad (PING) y transferir archivos cifrados AES-256-GCM hacia otro SyncHide.
 */
object ClienteSyncLan {

    private const val TIMEOUT_CONEXION_MS = 8_000
    private const val TIMEOUT_LECTURA_MS = 60_000

    /**
     * Inicia la vinculación con otro dispositivo SyncHide usando el código de 6 dígitos mostrado en pantalla.
     * Al completar el apretón de manos, guarda la relación de confianza con clave compartida AES-256.
     */
    fun vincularConDispositivo(
        context: Context,
        ip: String,
        puerto: Int,
        codigo6Digitos: String
    ): DispositivoConfianza {
        val codigoLimpio = codigo6Digitos.filter { it.isDigit() }
        require(codigoLimpio.length == 6) { "El código de vinculación debe tener 6 dígitos." }

        val prefs = PreferenciasSeguras(context)
        val sal = CriptoLan.generarBytesAleatorios(16)
        val nonce = CriptoLan.codificarBase64(CriptoLan.generarBytesAleatorios(12))
        val claveTemporal = CriptoLan.derivarClaveVinculacion(codigoLimpio, sal)
        val prueba = CriptoLan.calcularHmac(claveTemporal, "PAIR|${prefs.idDispositivoLocal}|$nonce")

        val puertoLocal = if (ServidorSyncLan.puertoActivo > 0) {
            ServidorSyncLan.puertoActivo
        } else {
            prefs.puertoServidorLan
        }

        Socket().use { socket ->
            socket.connect(InetSocketAddress(ip.trim(), puerto), TIMEOUT_CONEXION_MS)
            socket.soTimeout = TIMEOUT_LECTURA_MS

            val salida = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
            val entrada = DataInputStream(BufferedInputStream(socket.getInputStream()))

            ProtocoloLan.escribirJson(
                salida,
                JSONObject().apply {
                    put("accion", "PAIR")
                    put("idDispositivo", prefs.idDispositivoLocal)
                    put("nombre", prefs.nombreDispositivoLocal)
                    put("puerto", puertoLocal)
                    put("sal", CriptoLan.codificarBase64(sal))
                    put("nonce", nonce)
                    put("prueba", prueba)
                }
            )

            val respuesta = ProtocoloLan.leerJson(entrada)
            if (respuesta.optString("estado") != "PAIR_OK") {
                throw IllegalStateException(respuesta.optString("mensaje", "Vinculación rechazada."))
            }

            val idRemoto = respuesta.getString("idDispositivo")
            val nombreRemoto = respuesta.optString("nombre", "SyncHide")
            val puertoRemoto = respuesta.optInt("puerto", puerto)
            val claveCifrada = CriptoLan.decodificarBase64(respuesta.getString("claveCompartidaCifrada"))
            val claveCompartidaBytes = CriptoLan.descifrarBloqueGcm(claveTemporal, claveCifrada)
            val claveCompartidaB64 = CriptoLan.codificarBase64(claveCompartidaBytes)

            val dispositivo = DispositivoConfianza(
                idDispositivo = idRemoto,
                nombre = nombreRemoto,
                ultimaIp = ip.trim(),
                puerto = puertoRemoto,
                claveCompartidaBase64 = claveCompartidaB64,
                activo = true,
                fechaVinculacion = System.currentTimeMillis(),
                ultimaConexion = System.currentTimeMillis()
            )
            BaseDatosSync.obtener(context).guardarDispositivoConfianza(dispositivo)
            BaseDatosSync.obtener(context).registrarEvento(
                "RED",
                "Vinculado con $nombreRemoto (${ip.trim()}:$puertoRemoto)."
            )
            return dispositivo
        }
    }

    /**
     * Comprueba conectividad y validez de la relación de confianza con un dispositivo vinculado.
     */
    fun probarConexion(context: Context, peer: DispositivoConfianza): String {
        val prefs = PreferenciasSeguras(context)
        val claveBytes = CriptoLan.decodificarBase64(peer.claveCompartidaBase64)
        val ts = System.currentTimeMillis()
        val nonce = CriptoLan.codificarBase64(CriptoLan.generarBytesAleatorios(12))
        val firma = CriptoLan.calcularHmac(claveBytes, "PING|${prefs.idDispositivoLocal}|$ts|$nonce|")

        val puertoLocal = if (ServidorSyncLan.puertoActivo > 0) ServidorSyncLan.puertoActivo else prefs.puertoServidorLan

        Socket().use { socket ->
            socket.connect(InetSocketAddress(peer.ultimaIp, peer.puerto), TIMEOUT_CONEXION_MS)
            socket.soTimeout = 15_000

            val salida = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
            val entrada = DataInputStream(BufferedInputStream(socket.getInputStream()))

            ProtocoloLan.escribirJson(
                salida,
                JSONObject().apply {
                    put("accion", "PING")
                    put("idDispositivo", prefs.idDispositivoLocal)
                    put("nombre", prefs.nombreDispositivoLocal)
                    put("puerto", puertoLocal)
                    put("timestamp", ts)
                    put("nonce", nonce)
                    put("firma", firma)
                }
            )

            val resp = ProtocoloLan.leerJson(entrada)
            if (resp.optString("estado") != "PONG") {
                throw IllegalStateException(resp.optString("mensaje", "El dispositivo rechazó la conexión."))
            }
            val nombre = resp.optString("nombre", peer.nombre)
            val db = BaseDatosSync.obtener(context)
            db.actualizarDireccionDispositivo(peer.idDispositivo, peer.ultimaIp, peer.puerto, nombre)
            db.marcarUltimaConexionDispositivo(peer.idDispositivo)
            return "Conectado con $nombre (${peer.ultimaIp})"
        }
    }

    /**
     * Envía un archivo cifrado (AES-256-GCM por bloques) a un dispositivo SyncHide de confianza.
     */
    fun subirArchivo(
        context: Context,
        peer: DispositivoConfianza,
        carpetaRemota: String,
        rutaRelativa: String,
        mimeType: String,
        tamano: Long,
        abrirEntrada: () -> InputStream?
    ) {
        val prefs = PreferenciasSeguras(context)
        val claveBytes = CriptoLan.decodificarBase64(peer.claveCompartidaBase64)
        val ts = System.currentTimeMillis()
        val nonce = CriptoLan.codificarBase64(CriptoLan.generarBytesAleatorios(12))
        val extra = "$carpetaRemota|$rutaRelativa|$tamano"
        val firma = CriptoLan.calcularHmac(claveBytes, "UPLOAD_FILE|${prefs.idDispositivoLocal}|$ts|$nonce|$extra")
        val puertoLocal = if (ServidorSyncLan.puertoActivo > 0) ServidorSyncLan.puertoActivo else prefs.puertoServidorLan

        val flujoLocal = abrirEntrada()
            ?: throw IllegalStateException("No se pudo leer el archivo local '$rutaRelativa'.")

        flujoLocal.use { input ->
            Socket().use { socket ->
                socket.connect(InetSocketAddress(peer.ultimaIp, peer.puerto), TIMEOUT_CONEXION_MS)
                socket.soTimeout = TIMEOUT_LECTURA_MS

                val salida = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                val entrada = DataInputStream(BufferedInputStream(socket.getInputStream()))

                ProtocoloLan.escribirJson(
                    salida,
                    JSONObject().apply {
                        put("accion", "UPLOAD_FILE")
                        put("idDispositivo", prefs.idDispositivoLocal)
                        put("nombre", prefs.nombreDispositivoLocal)
                        put("puerto", puertoLocal)
                        put("carpetaRemota", carpetaRemota)
                        put("rutaRelativa", rutaRelativa)
                        put("mimeType", mimeType)
                        put("tamano", tamano)
                        put("timestamp", ts)
                        put("nonce", nonce)
                        put("firma", firma)
                    }
                )

                val respReady = ProtocoloLan.leerJson(entrada)
                if (respReady.optString("estado") != "READY") {
                    throw IllegalStateException(respReady.optString("mensaje", "El receptor rechazó el archivo."))
                }

                CriptoLan.enviarFlujoCifrado(salida, input, claveBytes)

                val respFinal = ProtocoloLan.leerJson(entrada)
                if (respFinal.optString("estado") != "UPLOAD_OK") {
                    throw IllegalStateException(respFinal.optString("mensaje", "Error confirmando la recepción."))
                }
            }
        }
    }
}
