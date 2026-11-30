package com.ea.synchide.red

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.ea.synchide.datos.BaseDatosSync
import com.ea.synchide.datos.DispositivoConfianza
import com.ea.synchide.datos.PreferenciasSeguras
import com.ea.synchide.sincronizacion.MotorSincronizacion
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Servidor TCP local en Wi-Fi que atiende vinculaciones seguras (PAIR),
 * comprobaciones de confianza (PING) y recepción cifrada de archivos (UPLOAD_FILE).
 */
object ServidorSyncLan {

    private val enMarcha = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var ejecutorAceptacion: ExecutorService? = null
    private var ejecutorClientes: ExecutorService? = null

    @Volatile
    var puertoActivo: Int = 0
        private set

    fun estaActivo(): Boolean = enMarcha.get() && serverSocket?.isClosed == false

    @Synchronized
    fun iniciar(context: Context): Int {
        if (estaActivo()) return puertoActivo

        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        val puertoDeseado = prefs.puertoServidorLan

        val socket = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(puertoDeseado))
            }
        } catch (_: Exception) {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(0))
            }
        }

        serverSocket = socket
        puertoActivo = socket.localPort
        enMarcha.set(true)

        ejecutorAceptacion = Executors.newSingleThreadExecutor()
        ejecutorClientes = Executors.newFixedThreadPool(4)

        ejecutorAceptacion?.execute {
            while (enMarcha.get() && !socket.isClosed) {
                try {
                    val cliente = socket.accept()
                    ejecutorClientes?.execute {
                        manejarCliente(appCtx, cliente)
                    }
                } catch (_: Exception) {
                    if (!enMarcha.get()) break
                }
            }
        }

        DescubridorLan.iniciarAnuncio(appCtx, puertoActivo)
        MotorSincronizacion.notificarCambiosUi(appCtx)
        return puertoActivo
    }

    @Synchronized
    fun detener(context: Context) {
        enMarcha.set(false)
        puertoActivo = 0
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        ejecutorAceptacion?.shutdownNow()
        ejecutorClientes?.shutdownNow()
        ejecutorAceptacion = null
        ejecutorClientes = null
        DescubridorLan.detenerAnuncio(context.applicationContext)
        MotorSincronizacion.notificarCambiosUi(context.applicationContext)
    }

    private fun manejarCliente(context: Context, socket: Socket) {
        socket.use { s ->
            s.soTimeout = 60_000
            val entrada = DataInputStream(BufferedInputStream(s.getInputStream()))
            val salida = DataOutputStream(BufferedOutputStream(s.getOutputStream()))
            val ipRemota = s.inetAddress?.hostAddress ?: ""

            try {
                val cabecera = ProtocoloLan.leerJson(entrada)
                when (cabecera.optString("accion")) {
                    "PAIR" -> atenderVinculacion(context, cabecera, ipRemota, salida)
                    "PING" -> atenderPing(context, cabecera, ipRemota, salida)
                    "UPLOAD_FILE" -> atenderSubidaArchivo(context, cabecera, ipRemota, entrada, salida)
                    else -> responderError(salida, "Acción no reconocida.")
                }
            } catch (e: Exception) {
                try {
                    responderError(salida, e.message ?: "Error procesando solicitud.")
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun atenderVinculacion(
        context: Context,
        cabecera: JSONObject,
        ipRemota: String,
        salida: DataOutputStream
    ) {
        val vigente = GestorVinculacion.obtenerCodigoVigente()
        if (vigente == null) {
            responderError(salida, "No hay ningún código de vinculación activo en este dispositivo.")
            return
        }

        val idRemoto = cabecera.optString("idDispositivo").trim()
        val nombreRemoto = cabecera.optString("nombre").trim().ifEmpty { "Dispositivo SyncHide" }
        val puertoRemoto = cabecera.optInt("puerto", PreferenciasSeguras.PUERTO_DEFECTO_LAN)
        val salB64 = cabecera.optString("sal")
        val nonce = cabecera.optString("nonce")
        val pruebaHmac = cabecera.optString("prueba")

        if (idRemoto.isEmpty() || salB64.isEmpty() || nonce.isEmpty() || pruebaHmac.isEmpty()) {
            responderError(salida, "Solicitud de vinculación incompleta.")
            return
        }

        val sal = CriptoLan.decodificarBase64(salB64)
        val claveTemporal = CriptoLan.derivarClaveVinculacion(vigente.first, sal)
        val mensajePrueba = "PAIR|$idRemoto|$nonce"

        if (!CriptoLan.verificarHmac(claveTemporal, mensajePrueba, pruebaHmac)) {
            GestorVinculacion.registrarFalloVinculacion()
            BaseDatosSync.obtener(context).registrarEvento(
                "SEGURIDAD",
                "Intento de vinculación rechazado desde $ipRemota (código incorrecto)."
            )
            MotorSincronizacion.notificarCambiosUi(context)
            responderError(salida, "Código de vinculación incorrecto.")
            return
        }

        // Código correcto: generar clave compartida de 256 bits y cifrarla con claveTemporal
        val claveCompartidaB64 = CriptoLan.generarClaveCompartidaBase64()
        val claveCompartidaBytes = CriptoLan.decodificarBase64(claveCompartidaB64)
        val claveCifrada = CriptoLan.cifrarBloqueGcm(claveTemporal, claveCompartidaBytes)

        val db = BaseDatosSync.obtener(context)
        val prefs = PreferenciasSeguras(context)
        db.guardarDispositivoConfianza(
            DispositivoConfianza(
                idDispositivo = idRemoto,
                nombre = nombreRemoto,
                ultimaIp = ipRemota,
                puerto = puertoRemoto,
                claveCompartidaBase64 = claveCompartidaB64,
                activo = true,
                fechaVinculacion = System.currentTimeMillis(),
                ultimaConexion = System.currentTimeMillis()
            )
        )
        GestorVinculacion.consumirCodigoExitoso()
        db.registrarEvento("RED", "Vinculación de confianza establecida con $nombreRemoto ($ipRemota).")
        MotorSincronizacion.notificarCambiosUi(context)

        ProtocoloLan.escribirJson(
            salida,
            JSONObject().apply {
                put("estado", "PAIR_OK")
                put("idDispositivo", prefs.idDispositivoLocal)
                put("nombre", prefs.nombreDispositivoLocal)
                put("puerto", puertoActivo)
                put("claveCompartidaCifrada", CriptoLan.codificarBase64(claveCifrada))
            }
        )
    }

    private fun atenderPing(
        context: Context,
        cabecera: JSONObject,
        ipRemota: String,
        salida: DataOutputStream
    ) {
        val peer = autenticarPeer(context, cabecera, "PING", "") ?: run {
            responderError(salida, "Dispositivo no autorizado o firma inválida.")
            return
        }
        val db = BaseDatosSync.obtener(context)
        val puertoRemoto = cabecera.optInt("puerto", peer.puerto)
        val nombreRemoto = cabecera.optString("nombre", peer.nombre)
        db.actualizarDireccionDispositivo(peer.idDispositivo, ipRemota, puertoRemoto, nombreRemoto)
        db.marcarUltimaConexionDispositivo(peer.idDispositivo)

        val prefs = PreferenciasSeguras(context)
        ProtocoloLan.escribirJson(
            salida,
            JSONObject().apply {
                put("estado", "PONG")
                put("idDispositivo", prefs.idDispositivoLocal)
                put("nombre", prefs.nombreDispositivoLocal)
                put("puerto", puertoActivo)
            }
        )
    }

    private fun atenderSubidaArchivo(
        context: Context,
        cabecera: JSONObject,
        ipRemota: String,
        entrada: DataInputStream,
        salida: DataOutputStream
    ) {
        val carpetaRemota = cabecera.optString("carpetaRemota").trim()
        val rutaRelativa = cabecera.optString("rutaRelativa").trim()
        val mimeType = cabecera.optString("mimeType", "application/octet-stream")
        val tamano = cabecera.optLong("tamano", 0L)

        val extraFirma = "$carpetaRemota|$rutaRelativa|$tamano"
        val peer = autenticarPeer(context, cabecera, "UPLOAD_FILE", extraFirma) ?: run {
            responderError(salida, "Dispositivo sin relación de confianza o firma inválida.")
            return
        }
        if (!peer.activo) {
            responderError(salida, "La confianza con este dispositivo está pausada en el receptor.")
            return
        }

        val db = BaseDatosSync.obtener(context)
        db.actualizarDireccionDispositivo(
            peer.idDispositivo,
            ipRemota,
            cabecera.optInt("puerto", peer.puerto),
            cabecera.optString("nombre", peer.nombre)
        )

        // Confirmar listo para recibir flujo cifrado
        ProtocoloLan.escribirJson(salida, JSONObject().put("estado", "READY"))

        val claveBytes = CriptoLan.decodificarBase64(peer.claveCompartidaBase64)
        val nombreDispositivoOrigen = ProtocoloLan.sanitizarSegmento(peer.nombre)
        val nombreCarpetaSeguro = ProtocoloLan.sanitizarSegmento(carpetaRemota)

        val bytesEscritos = guardarArchivoRecibido(
            context = context,
            nombreOrigen = nombreDispositivoOrigen,
            carpetaDestino = nombreCarpetaSeguro,
            rutaRelativa = rutaRelativa,
            mimeType = mimeType,
            lector = { streamSalida ->
                CriptoLan.recibirFlujoCifrado(entrada, streamSalida, claveBytes)
            }
        )

        db.marcarUltimaConexionDispositivo(peer.idDispositivo)
        db.registrarEvento("RECIBIDO", "${peer.nombre} → $carpetaRemota/$rutaRelativa (${bytesEscritos / 1024L} KB)")
        MotorSincronizacion.notificarCambiosUi(context)

        ProtocoloLan.escribirJson(
            salida,
            JSONObject().apply {
                put("estado", "UPLOAD_OK")
                put("bytes", bytesEscritos)
            }
        )
    }

    private fun autenticarPeer(
        context: Context,
        cabecera: JSONObject,
        accion: String,
        extra: String
    ): DispositivoConfianza? {
        val idRemoto = cabecera.optString("idDispositivo").trim()
        val ts = cabecera.optLong("timestamp", 0L)
        val nonce = cabecera.optString("nonce")
        val firma = cabecera.optString("firma")
        if (idRemoto.isEmpty() || nonce.isEmpty() || firma.isEmpty()) return null
        if (!CriptoLan.esTimestampValido(ts)) return null

        val peer = BaseDatosSync.obtener(context).obtenerDispositivoPorIdRemoto(idRemoto) ?: return null
        if (peer.claveCompartidaBase64.isEmpty()) return null

        val claveBytes = CriptoLan.decodificarBase64(peer.claveCompartidaBase64)
        val mensaje = "$accion|$idRemoto|$ts|$nonce|$extra"
        return if (CriptoLan.verificarHmac(claveBytes, mensaje, firma)) peer else null
    }

    private fun guardarArchivoRecibido(
        context: Context,
        nombreOrigen: String,
        carpetaDestino: String,
        rutaRelativa: String,
        mimeType: String,
        lector: (java.io.OutputStream) -> Long
    ): Long {
        val segmentos = rutaRelativa.split('/').filter { it.isNotBlank() }.map { ProtocoloLan.sanitizarSegmento(it) }
        val nombreArchivo = segmentos.lastOrNull() ?: "archivo"
        val subcarpetas = if (segmentos.size > 1) segmentos.dropLast(1) else emptyList()
        val rutaCarpetas = listOf(nombreOrigen, carpetaDestino) + subcarpetas

        val prefs = PreferenciasSeguras(context)
        val uriRecepcion = prefs.uriCarpetaRecepcion
        if (uriRecepcion.isNotBlank()) {
            try {
                return guardarEnArbolSaf(context, Uri.parse(uriRecepcion), rutaCarpetas, nombreArchivo, mimeType, lector)
            } catch (_: Exception) {
                // Si el permiso SAF expiró, usar almacenamiento privado de la app como respaldo seguro
            }
        }

        val raiz = context.getExternalFilesDir("Recibidos") ?: File(context.filesDir, "Recibidos")
        var dir = raiz
        for (seg in rutaCarpetas) {
            dir = File(dir, seg)
        }
        if (!dir.exists()) dir.mkdirs()

        val destino = File(dir, nombreArchivo)
        val temporal = File(dir, ".$nombreArchivo.part")
        val bytes = FileOutputStream(temporal).use { fos ->
            BufferedOutputStream(fos).use { bos -> lector(bos) }
        }
        if (destino.exists()) destino.delete()
        temporal.renameTo(destino)
        return bytes
    }

    private fun guardarEnArbolSaf(
        context: Context,
        treeUri: Uri,
        carpetas: List<String>,
        nombreArchivo: String,
        mimeType: String,
        lector: (java.io.OutputStream) -> Long
    ): Long {
        val cr = context.contentResolver
        var docIdActual = DocumentsContract.getTreeDocumentId(treeUri)

        for (carpeta in carpetas) {
            val existente = buscarHijoSaf(context, treeUri, docIdActual, carpeta, soloDirectorios = true)
            docIdActual = if (existente != null) {
                existente
            } else {
                val padreUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docIdActual)
                val creadaUri = DocumentsContract.createDocument(
                    cr,
                    padreUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    carpeta
                ) ?: throw IllegalStateException("No se pudo crear subcarpeta SAF: $carpeta")
                DocumentsContract.getDocumentId(creadaUri)
            }
        }

        val archivoExistenteId = buscarHijoSaf(context, treeUri, docIdActual, nombreArchivo, soloDirectorios = false)
        val archivoUri = if (archivoExistenteId != null) {
            DocumentsContract.buildDocumentUriUsingTree(treeUri, archivoExistenteId)
        } else {
            val padreUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docIdActual)
            DocumentsContract.createDocument(
                cr,
                padreUri,
                mimeType.ifBlank { "application/octet-stream" },
                nombreArchivo
            ) ?: throw IllegalStateException("No se pudo crear archivo SAF: $nombreArchivo")
        }

        val salida = cr.openOutputStream(archivoUri, "wt")
            ?: throw IllegalStateException("No se pudo abrir flujo de escritura SAF.")
        return salida.use { os ->
            BufferedOutputStream(os).use { bos -> lector(bos) }
        }
    }

    private fun buscarHijoSaf(
        context: Context,
        treeUri: Uri,
        parentDocId: String,
        nombreBuscado: String,
        soloDirectorios: Boolean
    ): String? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val proy = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        context.contentResolver.query(childrenUri, proy, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val nombre = c.getString(1) ?: continue
                val mime = c.getString(2).orEmpty()
                val esDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                if (nombre == nombreBuscado && esDir == soloDirectorios) {
                    return id
                }
            }
        }
        return null
    }

    private fun responderError(salida: DataOutputStream, mensaje: String) {
        ProtocoloLan.escribirJson(
            salida,
            JSONObject().apply {
                put("estado", "ERROR")
                put("mensaje", mensaje)
            }
        )
    }
}
