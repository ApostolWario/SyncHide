package com.ea.synchide.red

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.DocumentsContract
import com.ea.synchide.datos.BaseDatosSync
import com.ea.synchide.datos.CarpetaSincronizacion
import com.ea.synchide.datos.DireccionSync
import com.ea.synchide.datos.DispositivoConfianza
import com.ea.synchide.datos.PreferenciasSeguras
import com.ea.synchide.datos.RegistroArchivo
import com.ea.synchide.datos.RolLocal
import com.ea.synchide.datos.RolRemoto
import com.ea.synchide.seguridad.GestorPermisosAlmacenamiento
import com.ea.synchide.sincronizacion.ExploradorSaf
import com.ea.synchide.sincronizacion.MotorSincronizacion
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Servidor TCP local en Wi-Fi (cifrado AES-256-GCM + HMAC-SHA256).
 * - Como SERVIDOR: acepta vinculaciones (creando carpeta del cliente), recibe archivos (UPLOAD_FILE).
 * - Como CLIENTE: atiende órdenes autenticadas de su SERVIDOR vinculado (gestión remota de carpetas,
 *   dirección de sincronización, exploración de directorios, miniaturas, streaming por rangos y
 *   recepción de archivos Servidor→Cliente).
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
        ejecutorClientes = Executors.newFixedThreadPool(8)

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

    /**
     * Raíz por defecto para guardar archivos recibidos o descargados en el Servidor:
     * `/storage/emulated/0` (almacenamiento compartido) cuando existe permiso completo,
     * con respaldo en almacenamiento privado de la app si aún no se concedió.
     */
    fun obtenerRaizRecepcionPorDefecto(context: Context): File {
        if (GestorPermisosAlmacenamiento.tienePermisoCompleto(context)) {
            val externo = Environment.getExternalStorageDirectory()
            if (externo != null && (externo.exists() || externo.mkdirs())) {
                return externo
            }
        }
        return context.getExternalFilesDir("Recibidos") ?: File(context.filesDir, "Recibidos")
    }

    /**
     * Crea o asegura la carpeta de recepción con el nombre del dispositivo Cliente en el Servidor
     * (`/storage/emulated/0/<nombre_cliente>/` por defecto).
     */
    fun asegurarCarpetaRecepcionCliente(context: Context, nombreCliente: String): File? {
        val nombreSeguro = ProtocoloLan.sanitizarSegmento(nombreCliente)
        val prefs = PreferenciasSeguras(context)
        val uriRecepcion = prefs.uriCarpetaRecepcion
        if (uriRecepcion.isNotBlank()) {
            try {
                asegurarSubcarpetaEnSaf(context, Uri.parse(uriRecepcion), listOf(nombreSeguro))
                return null
            } catch (_: Exception) {
            }
        }
        val raiz = obtenerRaizRecepcionPorDefecto(context)
        val dirCliente = File(raiz, nombreSeguro)
        if (!dirCliente.exists()) dirCliente.mkdirs()
        return dirCliente
    }

    /**
     * Devuelve el directorio local (File) de recepción para un cliente/carpeta cuando se usa
     * almacenamiento directo (`/storage/emulated/0/<nombre_cliente>/<carpetaRemota>` por defecto).
     */
    fun obtenerDirectorioRecepcionLocal(context: Context, nombreCliente: String, carpetaRemota: String): File {
        val raiz = obtenerRaizRecepcionPorDefecto(context)
        return File(
            File(raiz, ProtocoloLan.sanitizarSegmento(nombreCliente)),
            ProtocoloLan.sanitizarSegmento(carpetaRemota)
        )
    }

    private fun manejarCliente(context: Context, socket: Socket) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = try {
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SyncHide:LanRequest")?.apply {
                setReferenceCounted(false)
                acquire(120_000L)
            }
        } catch (_: Exception) {
            null
        }

        try {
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
                        "UPLOAD_FILE" -> atenderSubidaDeCliente(context, cabecera, ipRemota, entrada, salida)
                        "PUSH_FILE_TO_CLIENT" -> atenderArchivoDesdeServidor(context, cabecera, ipRemota, entrada, salida)
                        "LIST_DIR" -> atenderListarDirectorio(context, cabecera, salida)
                        "LIST_SYNC_FOLDERS" -> atenderListarCarpetasSync(context, cabecera, salida)
                        "ADD_SYNC_FOLDER" -> atenderAnadirCarpetaSync(context, cabecera, salida)
                        "REMOVE_SYNC_FOLDER" -> atenderEliminarCarpetaSync(context, cabecera, salida)
                        "SET_SYNC_DIRECTION" -> atenderCambiarDireccionSync(context, cabecera, salida)
                        "GET_THUMBNAIL" -> atenderMiniatura(context, cabecera, salida)
                        "GET_FILE_INFO" -> atenderInfoArchivo(context, cabecera, salida)
                        "GET_FILE_RANGE" -> atenderRangoArchivo(context, cabecera, salida)
                        "DELETE_FILE" -> atenderEliminarArchivo(context, cabecera, salida)
                        "RENAME_FILE" -> atenderRenombrarArchivo(context, cabecera, salida)
                        "TRIGGER_SYNC" -> atenderDispararSyncDesdeServidor(context, cabecera, ipRemota, salida)
                        "GET_SYNC_STATUS" -> atenderEstadoSyncParaServidor(context, cabecera, salida)
                        "CANCEL_SYNC" -> atenderCancelarSyncDesdeServidor(context, cabecera, salida)
                        else -> responderError(salida, "Acción no reconocida.")
                    }
                } catch (e: Exception) {
                    try {
                        responderError(salida, e.message ?: "Error procesando solicitud.")
                    } catch (_: Exception) {
                    }
                }
            }
        } finally {
            try {
                if (wakeLock?.isHeld == true) wakeLock.release()
            } catch (_: Exception) {
            }
        }
    }

    // --- Vinculación (quien genera el código es SERVIDOR; quien lo introduce es CLIENTE) ---

    private fun atenderVinculacion(
        context: Context,
        cabecera: JSONObject,
        ipRemota: String,
        salida: DataOutputStream
    ) {
        if (PreferenciasSeguras(context).rolLocal == RolLocal.CLIENTE) {
            responderError(salida, "Este dispositivo está en modo Cliente. Genera el código en el dispositivo Servidor.")
            return
        }
        val vigente = GestorVinculacion.obtenerCodigoVigente()
        if (vigente == null) {
            responderError(salida, "No hay ningún código de vinculación activo en este dispositivo.")
            return
        }

        val idRemoto = cabecera.optString("idDispositivo").trim()
        val nombreRemoto = cabecera.optString("nombre").trim().ifEmpty { "Cliente SyncHide" }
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

        val claveCompartidaB64 = CriptoLan.generarClaveCompartidaBase64()
        val claveCompartidaBytes = CriptoLan.decodificarBase64(claveCompartidaB64)
        val claveCifrada = CriptoLan.cifrarBloqueGcm(claveTemporal, claveCompartidaBytes)

        val db = BaseDatosSync.obtener(context)
        val prefs = PreferenciasSeguras(context)
        // Este dispositivo generó el código (es SERVIDOR) → el entrante se guarda con rol CLIENTE
        db.guardarDispositivoConfianza(
            DispositivoConfianza(
                idDispositivo = idRemoto,
                nombre = nombreRemoto,
                ultimaIp = ipRemota,
                puerto = puertoRemoto,
                claveCompartidaBase64 = claveCompartidaB64,
                rolRemoto = RolRemoto.CLIENTE,
                activo = true,
                fechaVinculacion = System.currentTimeMillis(),
                ultimaConexion = System.currentTimeMillis()
            )
        )
        // Crear automáticamente la carpeta de recepción con el nombre del dispositivo Cliente
        asegurarCarpetaRecepcionCliente(context, nombreRemoto)

        GestorVinculacion.consumirCodigoExitoso()
        db.registrarEvento(
            "RED",
            "Cliente «$nombreRemoto» ($ipRemota) vinculado. Carpeta de recepción creada."
        )
        MotorSincronizacion.notificarCambiosUi(context)

        ProtocoloLan.escribirJson(
            salida,
            JSONObject().apply {
                put("estado", "PAIR_OK")
                put("idDispositivo", prefs.idDispositivoLocal)
                put("nombre", prefs.nombreDispositivoLocal)
                put("puerto", puertoActivo)
                put("rolAsignadoAlEmisor", RolRemoto.CLIENTE.codigo)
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
        db.actualizarDireccionDispositivo(
            peer.idDispositivo,
            ipRemota,
            cabecera.optInt("puerto", peer.puerto),
            cabecera.optString("nombre", peer.nombre)
        )
        GestorVinculacion.registrarEstadoConexion(peer.idDispositivo, true)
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

    // --- Recepción de archivo en SERVIDOR (Cliente → Servidor) ---

    private fun atenderSubidaDeCliente(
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
        val ultimaMod = cabecera.optLong("ultimaModificacion", 0L)
        val indiceArchivo = cabecera.optInt("indiceArchivo", 0)
        val totalArchivos = cabecera.optInt("totalArchivos", 0)

        val extraFirma = "$carpetaRemota|$rutaRelativa|$tamano"
        val peer = autenticarPeer(context, cabecera, "UPLOAD_FILE", extraFirma) ?: run {
            responderError(salida, "Dispositivo sin relación de confianza o firma inválida.")
            return
        }
        if (!peer.activo) {
            responderError(salida, "La confianza con este dispositivo está pausada en el servidor.")
            return
        }

        val db = BaseDatosSync.obtener(context)
        db.actualizarDireccionDispositivo(
            peer.idDispositivo,
            ipRemota,
            cabecera.optInt("puerto", peer.puerto),
            cabecera.optString("nombre", peer.nombre)
        )
        GestorVinculacion.registrarEstadoConexion(peer.idDispositivo, true)

        ProtocoloLan.escribirJson(salida, JSONObject().put("estado", "READY"))

        val claveBytes = CriptoLan.decodificarBase64(peer.claveCompartidaBase64)
        val nombreClienteSeguro = ProtocoloLan.sanitizarSegmento(peer.nombre)
        val nombreCarpetaSeguro = ProtocoloLan.sanitizarSegmento(carpetaRemota)
        val nombreArchivo = rutaRelativa.substringAfterLast('/').ifBlank { rutaRelativa }

        MotorSincronizacion.notificarRecepcionPasiva(
            context = context,
            nombreCliente = peer.nombre,
            carpetaRemota = carpetaRemota,
            nombreArchivo = nombreArchivo,
            indiceArchivo = indiceArchivo,
            totalArchivos = totalArchivos,
            bytesRecibidosArchivo = 0L,
            tamanoArchivo = tamano
        )

        val bytesEscritos = try {
            guardarArchivoEnRecepcionServidor(
                context = context,
                nombreCliente = nombreClienteSeguro,
                carpetaDestino = nombreCarpetaSeguro,
                rutaRelativa = rutaRelativa,
                mimeType = mimeType,
                ultimaModificacion = ultimaMod,
                lector = { streamSalida ->
                    var acumulados = 0L
                    val contador = object : OutputStream() {
                        override fun write(b: Int) {
                            streamSalida.write(b)
                            acumulados++
                        }

                        override fun write(b: ByteArray, off: Int, len: Int) {
                            streamSalida.write(b, off, len)
                            acumulados += len
                            MotorSincronizacion.notificarRecepcionPasiva(
                                context = context,
                                nombreCliente = peer.nombre,
                                carpetaRemota = carpetaRemota,
                                nombreArchivo = nombreArchivo,
                                indiceArchivo = indiceArchivo,
                                totalArchivos = totalArchivos,
                                bytesRecibidosArchivo = acumulados,
                                tamanoArchivo = tamano
                            )
                        }

                        override fun flush() {
                            streamSalida.flush()
                        }
                    }
                    CriptoLan.recibirFlujoCifrado(entrada, contador, claveBytes)
                }
            )
        } finally {
            MotorSincronizacion.notificarFinArchivoRecepcionPasiva(
                context = context,
                nombreCliente = peer.nombre,
                carpetaRemota = carpetaRemota,
                nombreArchivo = nombreArchivo,
                indiceArchivo = indiceArchivo,
                totalArchivos = totalArchivos
            )
        }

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

    // --- Control remoto de sincronización en CLIENTE solicitado por su SERVIDOR ---

    private fun atenderDispararSyncDesdeServidor(
        context: Context,
        cabecera: JSONObject,
        ipRemota: String,
        salida: DataOutputStream
    ) {
        val peer = autenticarServidorRemoto(context, cabecera, "TRIGGER_SYNC", "") ?: run {
            responderError(salida, "Solo un Servidor autorizado puede iniciar la sincronización en este Cliente.")
            return
        }
        val db = BaseDatosSync.obtener(context)
        db.actualizarDireccionDispositivo(
            peer.idDispositivo,
            ipRemota,
            cabecera.optInt("puerto", peer.puerto),
            cabecera.optString("nombre", peer.nombre)
        )
        GestorVinculacion.registrarEstadoConexion(peer.idDispositivo, true)
        db.marcarUltimaConexionDispositivo(peer.idDispositivo)

        val (iniciada, sesionId) = MotorSincronizacion.iniciarSyncHaciaServidorEnFondo(
            context = context.applicationContext,
            idServidor = peer.idDispositivo,
            origen = "Servidor (${peer.nombre})"
        )

        ProtocoloLan.escribirJson(
            salida,
            JSONObject().apply {
                put("estado", if (iniciada) "SYNC_STARTED" else "ALREADY_RUNNING")
                put("sesionId", sesionId)
            }
        )
    }

    private fun atenderEstadoSyncParaServidor(
        context: Context,
        cabecera: JSONObject,
        salida: DataOutputStream
    ) {
        autenticarServidorRemoto(context, cabecera, "GET_SYNC_STATUS", "") ?: run {
            responderError(salida, "No autorizado para consultar el estado de sincronización.")
            return
        }
        val estado = MotorSincronizacion.obtenerInstantaneaSyncRemota()
        ProtocoloLan.escribirJson(
            salida,
            JSONObject().apply {
                put("estado", "SYNC_STATUS_OK")
                put("enCurso", estado.enCurso)
                put("indeterminado", estado.indeterminado)
                put("porcentaje", estado.porcentaje)
                put("procesados", estado.procesados)
                put("totalArchivos", estado.totalArchivos)
                put("archivoActual", estado.archivoActual)
                put("detalle", estado.detalle)
                put("cancelando", estado.cancelando)
                put("sesionId", estado.sesionId)
                put("ultimoResumen", estado.ultimoResumen)
                put("ultimosSubidos", estado.ultimosSubidos)
                put("ultimosActualizados", estado.ultimosActualizados)
                put("ultimosErrores", estado.ultimosErrores)
                put("ultimoCancelado", estado.ultimoCancelado)
            }
        )
    }

    private fun atenderCancelarSyncDesdeServidor(
        context: Context,
        cabecera: JSONObject,
        salida: DataOutputStream
    ) {
        autenticarServidorRemoto(context, cabecera, "CANCEL_SYNC", "") ?: run {
            responderError(salida, "No autorizado para cancelar la sincronización.")
            return
        }
        MotorSincronizacion.solicitarCancelacion(context.applicationContext)
        ProtocoloLan.escribirJson(
            salida,
            JSONObject().put("estado", "CANCEL_OK")
        )
    }

    // --- Recepción de archivo en CLIENTE enviado por su SERVIDOR (Servidor → Cliente / Bidireccional) ---

    private fun atenderArchivoDesdeServidor(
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
        val ultimaMod = cabecera.optLong("ultimaModificacion", 0L)

        val extraFirma = "$carpetaRemota|$rutaRelativa|$tamano"
        val peer = autenticarServidorRemoto(context, cabecera, "PUSH_FILE_TO_CLIENT", extraFirma) ?: run {
            responderError(salida, "Solo un dispositivo con rol Servidor autorizado puede enviar archivos aquí.")
            return
        }

        val db = BaseDatosSync.obtener(context)
        val carpeta = db.obtenerCarpetaPorNombreRemoto(carpetaRemota)
        if (carpeta == null) {
            responderError(salida, "La carpeta '$carpetaRemota' no existe en la lista del cliente.")
            return
        }
        if (carpeta.direccionSync == DireccionSync.CLIENTE_A_SERVIDOR) {
            responderError(salida, "Esta carpeta está configurada solo como Cliente → Servidor.")
            return
        }

        db.actualizarDireccionDispositivo(peer.idDispositivo, ipRemota, cabecera.optInt("puerto", peer.puerto))
        ProtocoloLan.escribirJson(salida, JSONObject().put("estado", "READY"))

        val claveBytes = CriptoLan.decodificarBase64(peer.claveCompartidaBase64)
        val dirLocal = ExploradorSaf.resolverDirectorioLocalSiExiste(carpeta.uriArbol)
            ?: throw IllegalStateException("Se requiere acceso de escritura al almacenamiento local del cliente.")

        val segmentos = rutaRelativa.split('/').filter { it.isNotBlank() }.map { ProtocoloLan.sanitizarSegmento(it) }
        val nombreArchivo = segmentos.lastOrNull() ?: "archivo"
        var dirDestino = dirLocal
        if (segmentos.size > 1) {
            for (sub in segmentos.dropLast(1)) {
                dirDestino = File(dirDestino, sub)
            }
        }
        if (!dirDestino.exists()) dirDestino.mkdirs()

        val archivoFinal = File(dirDestino, nombreArchivo)
        val temporal = File(dirDestino, ".$nombreArchivo.synchide.tmp")
        val bytes = FileOutputStream(temporal).use { fos ->
            BufferedOutputStream(fos).use { bos ->
                CriptoLan.recibirFlujoCifrado(entrada, bos, claveBytes)
            }
        }
        if (archivoFinal.exists()) archivoFinal.delete()
        temporal.renameTo(archivoFinal)
        if (ultimaMod > 0L) {
            archivoFinal.setLastModified(ultimaMod)
        }

        // Registrar el archivo en SQLite para evitar bucle de re-subida inmediata en modo bidireccional
        db.guardarRegistroArchivo(
            RegistroArchivo(
                carpetaId = carpeta.id,
                idDispositivoDestino = peer.idDispositivo,
                uriDocumento = Uri.fromFile(archivoFinal).toString(),
                rutaRelativa = segmentos.joinToString("/"),
                nombre = nombreArchivo,
                tamano = archivoFinal.length(),
                ultimaModificacion = archivoFinal.lastModified(),
                fechaSubida = System.currentTimeMillis(),
                estado = "OK"
            )
        )
        db.marcarUltimaConexionDispositivo(peer.idDispositivo)
        db.registrarEvento("DESC", "Desde servidor ${peer.nombre} → ${carpeta.nombreMostrar}/$rutaRelativa")
        MotorSincronizacion.notificarCambiosUi(context)

        ProtocoloLan.escribirJson(
            salida,
            JSONObject().apply {
                put("estado", "UPLOAD_OK")
                put("bytes", bytes)
            }
        )
    }

    // --- Órdenes de gestión remota y exploración (SERVIDOR → CLIENTE) ---

    private fun atenderListarDirectorio(
        context: Context,
        cabecera: JSONObject,
        salida: DataOutputStream
    ) {
        val rutaRelativa = ExploradorSaf.normalizarRutaRelativa(cabecera.optString("rutaRelativa", ""))
        if (autenticarServidorRemoto(context, cabecera, "LIST_DIR", rutaRelativa) == null) {
            responderError(salida, "Solo un Servidor de confianza puede explorar los directorios de este cliente.")
            return
        }
        if (!GestorPermisosAlmacenamiento.tienePermisoCompleto(context)) {
            responderError(
                salida,
                "El dispositivo cliente aún no tiene concedido el permiso «Acceso a todos los archivos». Actívalo en la pestaña Carpetas del cliente."
            )
            return
        }

        val dir = ExploradorSaf.resolverArchivoEnAlmacenamiento(rutaRelativa)
        if (!dir.exists() || !dir.isDirectory) {
            responderError(salida, "El directorio '$rutaRelativa' no existe.")
            return
        }

        val db = BaseDatosSync.obtener(context)
        val rutasSyncActivas = db.listarCarpetas().mapNotNull {
            ExploradorSaf.extraerRutaRelativaSiExiste(it.uriArbol)?.lowercase()
        }.toSet()

        val hijos = (dir.listFiles() ?: emptyArray())
            .filter { !ExploradorSaf.esArchivoTemporalSyncHide(it.name) }
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })

        val array = JSONArray()
        for (hijo in hijos) {
            val relHijo = if (rutaRelativa.isEmpty()) hijo.name else "$rutaRelativa/${hijo.name}"
            val esDir = hijo.isDirectory
            val obj = JSONObject().apply {
                put("nombre", hijo.name)
                put("rutaRelativa", relHijo)
                put("esDirectorio", esDir)
                put("tamano", if (esDir) 0L else hijo.length())
                put("ultimaModificacion", hijo.lastModified())
                put("mimeType", if (esDir) "inode/directory" else ExploradorSaf.deducirMimeType(hijo.name))
                put("estaSincronizada", esDir && rutasSyncActivas.contains(relHijo.lowercase()))
            }
            array.put(obj)
        }

        ProtocoloLan.escribirJson(
            salida,
            JSONObject().apply {
                put("estado", "DIR_OK")
                put("rutaActual", rutaRelativa)
                put("estaSincronizadaActual", rutaRelativa.isNotEmpty() && rutasSyncActivas.contains(rutaRelativa.lowercase()))
                put("entradas", array)
            }
        )
    }

    private fun atenderListarCarpetasSync(
        context: Context,
        cabecera: JSONObject,
        salida: DataOutputStream
    ) {
        if (autenticarServidorRemoto(context, cabecera, "LIST_SYNC_FOLDERS", "") == null) {
            responderError(salida, "Solo el Servidor vinculado puede consultar las carpetas sincronizadas.")
            return
        }
        val carpetas = BaseDatosSync.obtener(context).listarCarpetas()
        val array = JSONArray()
        for (c in carpetas) {
            val rutaLocal = ExploradorSaf.extraerRutaRelativaSiExiste(c.uriArbol) ?: c.nombreMostrar
            array.put(
                JSONObject().apply {
                    put("id", c.id)
                    put("rutaLocal", rutaLocal)
                    put("nombreMostrar", c.nombreMostrar)
                    put("carpetaRemota", c.carpetaRemota)
                    put("direccionSync", c.direccionSync.codigo)
                    put("modoCaliente", c.modoCaliente)
                    put("activa", c.activa)
                    put("archivosSubidos", c.archivosSubidos)
                    put("estadoUltimo", c.estadoUltimo)
                }
            )
        }
        ProtocoloLan.escribirJson(
            salida,
            JSONObject().apply {
                put("estado", "FOLDERS_OK")
                put("carpetas", array)
            }
        )
    }

    private fun atenderAnadirCarpetaSync(
        context: Context,
        cabecera: JSONObject,
        salida: DataOutputStream
    ) {
        val rutaRelativa = ExploradorSaf.normalizarRutaRelativa(cabecera.optString("rutaRelativa", ""))
        val direccionCodigo = cabecera.optString("direccionSync", DireccionSync.CLIENTE_A_SERVIDOR.codigo)
        if (autenticarServidorRemoto(context, cabecera, "ADD_SYNC_FOLDER", "$rutaRelativa|$direccionCodigo") == null) {
            responderError(salida, "No autorizado para añadir carpetas en este cliente.")
            return
        }
        if (rutaRelativa.isEmpty()) {
            responderError(salida, "Selecciona una subcarpeta concreta (no la raíz completa).")
            return
        }
        val dir = ExploradorSaf.resolverArchivoEnAlmacenamiento(rutaRelativa)
        if (!dir.exists() || !dir.isDirectory) {
            responderError(salida, "La carpeta '$rutaRelativa' no existe en el cliente.")
            return
        }

        val db = BaseDatosSync.obtener(context)
        val direccion = DireccionSync.desdeCodigo(direccionCodigo)
        val nombreRemoto = cabecera.optString("carpetaRemota").trim()
            .ifEmpty { ExploradorSaf.sugerirNombreRemoto(rutaRelativa) }

        val id = db.insertarOActualizarCarpeta(
            CarpetaSincronizacion(
                uriArbol = ExploradorSaf.crearIdentificadorRutaLocal(rutaRelativa),
                nombreMostrar = rutaRelativa,
                carpetaRemota = nombreRemoto,
                incluirSubcarpetas = true,
                modoCaliente = false,
                activa = true,
                direccionSync = direccion
            )
        )
        db.registrarEvento("SERVIDOR", "El servidor añadió la carpeta '$rutaRelativa' (${direccion.etiqueta}).")
        MotorSincronizacion.notificarCambiosUi(context)

        ProtocoloLan.escribirJson(
            salida,
            JSONObject().apply {
                put("estado", "OK")
                put("carpetaId", id)
            }
        )
    }

    private fun atenderEliminarCarpetaSync(
        context: Context,
        cabecera: JSONObject,
        salida: DataOutputStream
    ) {
        val carpetaId = cabecera.optLong("carpetaId", -1L)
        val rutaRelativa = ExploradorSaf.normalizarRutaRelativa(cabecera.optString("rutaRelativa", ""))
        if (autenticarServidorRemoto(context, cabecera, "REMOVE_SYNC_FOLDER", "$carpetaId|$rutaRelativa") == null) {
            responderError(salida, "No autorizado para eliminar carpetas en este cliente.")
            return
        }

        val db = BaseDatosSync.obtener(context)
        val objetivo = if (carpetaId > 0L) {
            db.obtenerCarpetaPorId(carpetaId)
        } else {
            db.listarCarpetas().firstOrNull {
                ExploradorSaf.extraerRutaRelativaSiExiste(it.uriArbol)?.equals(rutaRelativa, ignoreCase = true) == true
            }
        }

        if (objetivo != null) {
            db.eliminarCarpeta(objetivo.id)
            db.registrarEvento("SERVIDOR", "El servidor quitó la carpeta '${objetivo.nombreMostrar}' de la sincronización.")
            MotorSincronizacion.notificarCambiosUi(context)
        }

        ProtocoloLan.escribirJson(salida, JSONObject().put("estado", "OK"))
    }

    private fun atenderCambiarDireccionSync(
        context: Context,
        cabecera: JSONObject,
        salida: DataOutputStream
    ) {
        val carpetaId = cabecera.optLong("carpetaId", -1L)
        val direccionCodigo = cabecera.optString("direccionSync", DireccionSync.CLIENTE_A_SERVIDOR.codigo)
        if (autenticarServidorRemoto(context, cabecera, "SET_SYNC_DIRECTION", "$carpetaId|$direccionCodigo") == null) {
            responderError(salida, "Solo el Servidor puede cambiar la dirección de sincronización.")
            return
        }

        val db = BaseDatosSync.obtener(context)
        val carpeta = db.obtenerCarpetaPorId(carpetaId)
        if (carpeta == null) {
            responderError(salida, "Carpeta no encontrada en el cliente.")
            return
        }
        val nuevaDir = DireccionSync.desdeCodigo(direccionCodigo)
        db.actualizarDireccionSyncCarpeta(carpeta.id, nuevaDir)
        db.registrarEvento("SERVIDOR", "Dirección de '${carpeta.nombreMostrar}' cambiada a: ${nuevaDir.etiqueta}.")
        MotorSincronizacion.notificarCambiosUi(context)

        ProtocoloLan.escribirJson(salida, JSONObject().put("estado", "OK"))
    }

    private fun atenderEliminarArchivo(
        context: Context,
        cabecera: JSONObject,
        salida: DataOutputStream
    ) {
        val rutaRelativa = ExploradorSaf.normalizarRutaRelativa(cabecera.optString("rutaRelativa", ""))
        if (autenticarServidorRemoto(context, cabecera, "DELETE_FILE", rutaRelativa) == null) {
            responderError(salida, "Solo el Servidor vinculado puede eliminar archivos en este cliente.")
            return
        }
        if (!GestorPermisosAlmacenamiento.tienePermisoCompleto(context)) {
            responderError(salida, "El cliente no tiene permiso de acceso completo al almacenamiento.")
            return
        }
        if (rutaRelativa.isEmpty()) {
            responderError(salida, "No se puede eliminar la raíz del almacenamiento.")
            return
        }

        val objetivo = ExploradorSaf.resolverArchivoEnAlmacenamiento(rutaRelativa)
        if (!objetivo.exists()) {
            responderError(salida, "El archivo o carpeta no existe en el cliente.")
            return
        }

        val eraDir = objetivo.isDirectory
        val borrado = if (eraDir) objetivo.deleteRecursively() else objetivo.delete()
        if (!borrado) {
            responderError(salida, "No se pudo eliminar «${objetivo.name}» en el cliente.")
            return
        }

        val db = BaseDatosSync.obtener(context)
        if (eraDir) {
            val objetivoLower = rutaRelativa.lowercase()
            val prefijo = "$objetivoLower/"
            for (c in db.listarCarpetas()) {
                val r = ExploradorSaf.extraerRutaRelativaSiExiste(c.uriArbol)?.lowercase() ?: continue
                if (r == objetivoLower || r.startsWith(prefijo)) {
                    db.eliminarCarpeta(c.id)
                }
            }
        }

        db.registrarEvento("SERVIDOR", "Eliminado remotamente: /$rutaRelativa")
        MotorSincronizacion.notificarCambiosUi(context)
        ProtocoloLan.escribirJson(salida, JSONObject().put("estado", "OK"))
    }

    private fun atenderRenombrarArchivo(
        context: Context,
        cabecera: JSONObject,
        salida: DataOutputStream
    ) {
        val rutaRelativa = ExploradorSaf.normalizarRutaRelativa(cabecera.optString("rutaRelativa", ""))
        val nuevoNombreRaw = cabecera.optString("nuevoNombre", "").trim()
        if (autenticarServidorRemoto(context, cabecera, "RENAME_FILE", "$rutaRelativa|$nuevoNombreRaw") == null) {
            responderError(salida, "Solo el Servidor vinculado puede renombrar archivos en este cliente.")
            return
        }
        if (!GestorPermisosAlmacenamiento.tienePermisoCompleto(context)) {
            responderError(salida, "El cliente no tiene permiso de acceso completo al almacenamiento.")
            return
        }
        if (rutaRelativa.isEmpty()) {
            responderError(salida, "No se puede renombrar la raíz del almacenamiento.")
            return
        }
        if (nuevoNombreRaw.isEmpty() ||
            nuevoNombreRaw == "." ||
            nuevoNombreRaw == ".." ||
            nuevoNombreRaw.contains('/') ||
            nuevoNombreRaw.contains('\\') ||
            nuevoNombreRaw.contains('\u0000')
        ) {
            responderError(salida, "El nuevo nombre no es válido.")
            return
        }

        val nuevoNombre = ProtocoloLan.sanitizarSegmento(nuevoNombreRaw)
        val origen = ExploradorSaf.resolverArchivoEnAlmacenamiento(rutaRelativa)
        if (!origen.exists()) {
            responderError(salida, "El archivo o carpeta no existe en el cliente.")
            return
        }
        val padre = origen.parentFile ?: run {
            responderError(salida, "Directorio padre inválido.")
            return
        }

        val esDir = origen.isDirectory
        val nuevaRuta = if (rutaRelativa.contains('/')) {
            "${rutaRelativa.substringBeforeLast('/')}/$nuevoNombre"
        } else {
            nuevoNombre
        }

        if (origen.name == nuevoNombre) {
            ProtocoloLan.escribirJson(
                salida,
                JSONObject().apply {
                    put("estado", "RENAME_OK")
                    put("nuevaRuta", nuevaRuta)
                    put("nuevoNombre", nuevoNombre)
                    put("mimeType", if (esDir) "inode/directory" else ExploradorSaf.deducirMimeType(nuevoNombre))
                }
            )
            return
        }

        val destino = File(padre, nuevoNombre)
        if (destino.exists() && !origen.absolutePath.equals(destino.absolutePath, ignoreCase = true)) {
            responderError(salida, "Ya existe un elemento llamado «$nuevoNombre» en esa carpeta.")
            return
        }

        if (!origen.renameTo(destino)) {
            responderError(salida, "No se pudo renombrar «${origen.name}» a «$nuevoNombre».")
            return
        }

        val db = BaseDatosSync.obtener(context)
        if (esDir) {
            val origenLower = rutaRelativa.lowercase()
            val prefijo = "$origenLower/"
            for (c in db.listarCarpetas()) {
                val rActual = ExploradorSaf.extraerRutaRelativaSiExiste(c.uriArbol) ?: continue
                val rLower = rActual.lowercase()
                val rutaActualizada = when {
                    rLower == origenLower -> nuevaRuta
                    rLower.startsWith(prefijo) -> "$nuevaRuta/${rActual.substring(rutaRelativa.length + 1)}"
                    else -> null
                }
                if (rutaActualizada != null) {
                    db.eliminarCarpeta(c.id)
                    db.insertarOActualizarCarpeta(
                        c.copy(
                            id = 0L,
                            uriArbol = ExploradorSaf.crearIdentificadorRutaLocal(rutaActualizada),
                            nombreMostrar = rutaActualizada
                        )
                    )
                }
            }
        }

        db.registrarEvento("SERVIDOR", "Renombrado remotamente: /$rutaRelativa → /$nuevaRuta")
        MotorSincronizacion.notificarCambiosUi(context)

        ProtocoloLan.escribirJson(
            salida,
            JSONObject().apply {
                put("estado", "RENAME_OK")
                put("nuevaRuta", nuevaRuta)
                put("nuevoNombre", nuevoNombre)
                put("mimeType", if (esDir) "inode/directory" else ExploradorSaf.deducirMimeType(nuevoNombre))
            }
        )
    }

    // --- Miniaturas y Streaming por rangos (SERVIDOR → CLIENTE) ---

    private fun atenderMiniatura(
        context: Context,
        cabecera: JSONObject,
        salida: DataOutputStream
    ) {
        val rutaRelativa = ExploradorSaf.normalizarRutaRelativa(cabecera.optString("rutaRelativa", ""))
        val peer = autenticarServidorRemoto(context, cabecera, "GET_THUMBNAIL", rutaRelativa) ?: run {
            responderError(salida, "No autorizado.")
            return
        }

        val archivo = ExploradorSaf.resolverArchivoEnAlmacenamiento(rutaRelativa)
        if (!archivo.exists() || !archivo.isFile) {
            responderError(salida, "Archivo no encontrado.")
            return
        }

        val mime = ExploradorSaf.deducirMimeType(archivo.name)
        val jpegBytes = generarMiniaturaJpeg(archivo, mime)
        if (jpegBytes == null || jpegBytes.isEmpty()) {
            responderError(salida, "No se pudo generar miniatura.")
            return
        }

        val claveBytes = CriptoLan.decodificarBase64(peer.claveCompartidaBase64)
        val cifrada = CriptoLan.cifrarBloqueGcm(claveBytes, jpegBytes)
        ProtocoloLan.escribirJson(
            salida,
            JSONObject().apply {
                put("estado", "THUMB_OK")
                put("datosCifrados", CriptoLan.codificarBase64(cifrada))
            }
        )
    }

    private fun atenderInfoArchivo(
        context: Context,
        cabecera: JSONObject,
        salida: DataOutputStream
    ) {
        val rutaRelativa = ExploradorSaf.normalizarRutaRelativa(cabecera.optString("rutaRelativa", ""))
        if (autenticarServidorRemoto(context, cabecera, "GET_FILE_INFO", rutaRelativa) == null) {
            responderError(salida, "No autorizado.")
            return
        }
        val archivo = ExploradorSaf.resolverArchivoEnAlmacenamiento(rutaRelativa)
        if (!archivo.exists() || !archivo.isFile) {
            responderError(salida, "Archivo no encontrado.")
            return
        }
        ProtocoloLan.escribirJson(
            salida,
            JSONObject().apply {
                put("estado", "INFO_OK")
                put("nombre", archivo.name)
                put("tamano", archivo.length())
                put("ultimaModificacion", archivo.lastModified())
                put("mimeType", ExploradorSaf.deducirMimeType(archivo.name))
            }
        )
    }

    private fun atenderRangoArchivo(
        context: Context,
        cabecera: JSONObject,
        salida: DataOutputStream
    ) {
        val rutaRelativa = ExploradorSaf.normalizarRutaRelativa(cabecera.optString("rutaRelativa", ""))
        val offset = cabecera.optLong("offset", 0L).coerceAtLeast(0L)
        val longitudSolicitada = cabecera.optLong("longitud", -1L)

        val peer = autenticarServidorRemoto(
            context,
            cabecera,
            "GET_FILE_RANGE",
            "$rutaRelativa|$offset|$longitudSolicitada"
        ) ?: run {
            responderError(salida, "No autorizado.")
            return
        }

        val archivo = ExploradorSaf.resolverArchivoEnAlmacenamiento(rutaRelativa)
        if (!archivo.exists() || !archivo.isFile) {
            responderError(salida, "Archivo no encontrado.")
            return
        }

        val tamanoTotal = archivo.length()
        if (offset >= tamanoTotal && tamanoTotal > 0L) {
            responderError(salida, "Rango fuera de los límites del archivo.")
            return
        }
        val restante = (tamanoTotal - offset).coerceAtLeast(0L)
        val bytesAEnviar = if (longitudSolicitada > 0L) minOf(longitudSolicitada, restante) else restante

        ProtocoloLan.escribirJson(
            salida,
            JSONObject().apply {
                put("estado", "RANGE_OK")
                put("tamanoTotal", tamanoTotal)
                put("bytesEnviados", bytesAEnviar)
                put("mimeType", ExploradorSaf.deducirMimeType(archivo.name))
            }
        )

        val claveBytes = CriptoLan.decodificarBase64(peer.claveCompartidaBase64)
        RandomAccessFile(archivo, "r").use { raf ->
            raf.seek(offset)
            val streamAcotado = object : InputStream() {
                private var quedan = bytesAEnviar
                override fun read(): Int {
                    if (quedan <= 0L) return -1
                    val b = raf.read()
                    if (b != -1) quedan--
                    return b
                }
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (quedan <= 0L) return -1
                    val aLeer = minOf(len.toLong(), quedan).toInt()
                    val leidos = raf.read(b, off, aLeer)
                    if (leidos > 0) quedan -= leidos
                    return leidos
                }
            }
            CriptoLan.enviarFlujoCifrado(salida, streamAcotado, claveBytes)
        }
    }

    private fun generarMiniaturaJpeg(archivo: File, mime: String): ByteArray? {
        val bitmap: Bitmap? = try {
            when {
                mime.startsWith("image/") -> {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(archivo.absolutePath, opts)
                    val maxDim = maxOf(opts.outWidth, opts.outHeight)
                    var sample = 1
                    while (maxDim / sample > 260) {
                        sample *= 2
                    }
                    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                    BitmapFactory.decodeFile(archivo.absolutePath, decodeOpts)
                }
                mime.startsWith("video/") -> {
                    val mmr = MediaMetadataRetriever()
                    try {
                        mmr.setDataSource(archivo.absolutePath)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                            mmr.getScaledFrameAtTime(
                                1_000_000L,
                                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                                260,
                                260
                            ) ?: mmr.getFrameAtTime(0L)
                        } else {
                            mmr.getFrameAtTime(1_000_000L) ?: mmr.getFrameAtTime(0L)
                        }
                    } finally {
                        try {
                            mmr.release()
                        } catch (_: Exception) {
                        }
                    }
                }
                else -> null
            }
        } catch (_: Exception) {
            null
        }

        if (bitmap == null) return null
        return try {
            val escalado = if (bitmap.width > 260 || bitmap.height > 260) {
                val factor = 260f / maxOf(bitmap.width, bitmap.height).toFloat()
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * factor).toInt().coerceAtLeast(1),
                    (bitmap.height * factor).toInt().coerceAtLeast(1),
                    true
                )
            } else {
                bitmap
            }
            val baos = ByteArrayOutputStream()
            escalado.compress(Bitmap.CompressFormat.JPEG, 74, baos)
            if (escalado !== bitmap) escalado.recycle()
            bitmap.recycle()
            baos.toByteArray()
        } catch (_: Exception) {
            null
        }
    }

    // --- Autenticación HMAC ---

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

    private fun autenticarServidorRemoto(
        context: Context,
        cabecera: JSONObject,
        accion: String,
        extra: String
    ): DispositivoConfianza? {
        val peer = autenticarPeer(context, cabecera, accion, extra) ?: return null
        return if (peer.activo && peer.rolRemoto == RolRemoto.SERVIDOR) peer else null
    }

    // --- Almacenamiento de archivos recibidos en Servidor ---

    /**
     * Guarda un archivo descargado manualmente desde un Cliente en la carpeta de recepción del Servidor
     * bajo `<Recepción>/<NombreCliente>/Descargas/<nombreArchivo>`.
     */
    fun guardarArchivoDescargado(
        context: Context,
        nombreCliente: String,
        nombreArchivo: String,
        mimeType: String,
        ultimaModificacion: Long,
        lector: (OutputStream) -> Long
    ): Pair<Long, String> {
        val nombreClienteSeguro = ProtocoloLan.sanitizarSegmento(nombreCliente)
        val nombreSeguro = ProtocoloLan.sanitizarSegmento(nombreArchivo)
        val prefs = PreferenciasSeguras(context)
        val uriRecepcion = prefs.uriCarpetaRecepcion

        val bytes = guardarArchivoEnRecepcionServidor(
            context = context,
            nombreCliente = nombreClienteSeguro,
            carpetaDestino = "Descargas",
            rutaRelativa = nombreSeguro,
            mimeType = mimeType,
            ultimaModificacion = ultimaModificacion,
            lector = lector
        )

        val ubicacion = if (uriRecepcion.isNotBlank()) {
            val base = prefs.nombreCarpetaRecepcion.ifBlank { "Carpeta de recepción" }
            "$base/$nombreClienteSeguro/Descargas/$nombreSeguro"
        } else {
            val raiz = obtenerRaizRecepcionPorDefecto(context)
            File(File(File(raiz, nombreClienteSeguro), "Descargas"), nombreSeguro).absolutePath
        }
        return bytes to ubicacion
    }

    private fun guardarArchivoEnRecepcionServidor(
        context: Context,
        nombreCliente: String,
        carpetaDestino: String,
        rutaRelativa: String,
        mimeType: String,
        ultimaModificacion: Long,
        lector: (OutputStream) -> Long
    ): Long {
        val segmentos = rutaRelativa.split('/').filter { it.isNotBlank() }.map { ProtocoloLan.sanitizarSegmento(it) }
        val nombreArchivo = segmentos.lastOrNull() ?: "archivo"
        val subcarpetas = if (segmentos.size > 1) segmentos.dropLast(1) else emptyList()
        val rutaCarpetas = listOf(nombreCliente, carpetaDestino) + subcarpetas

        val prefs = PreferenciasSeguras(context)
        val uriRecepcion = prefs.uriCarpetaRecepcion
        if (uriRecepcion.isNotBlank()) {
            try {
                return guardarEnArbolSaf(context, Uri.parse(uriRecepcion), rutaCarpetas, nombreArchivo, mimeType, lector)
            } catch (_: Exception) {
            }
        }

        val raiz = obtenerRaizRecepcionPorDefecto(context)
        var dir = raiz
        for (seg in rutaCarpetas) {
            dir = File(dir, seg)
        }
        if (!dir.exists()) dir.mkdirs()

        val destino = File(dir, nombreArchivo)
        val temporal = File(dir, ".$nombreArchivo.synchide.part")
        val bytes = FileOutputStream(temporal).use { fos ->
            BufferedOutputStream(fos).use { bos -> lector(bos) }
        }
        if (destino.exists()) destino.delete()
        temporal.renameTo(destino)
        if (ultimaModificacion > 0L) {
            destino.setLastModified(ultimaModificacion)
        }
        try {
            MediaScannerConnection.scanFile(
                context.applicationContext,
                arrayOf(destino.absolutePath),
                arrayOf(mimeType),
                null
            )
        } catch (_: Exception) {
        }
        return bytes
    }

    private fun asegurarSubcarpetaEnSaf(context: Context, treeUri: Uri, carpetas: List<String>): String {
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
        return docIdActual
    }

    private fun guardarEnArbolSaf(
        context: Context,
        treeUri: Uri,
        carpetas: List<String>,
        nombreArchivo: String,
        mimeType: String,
        lector: (OutputStream) -> Long
    ): Long {
        val cr = context.contentResolver
        val docIdCarpeta = asegurarSubcarpetaEnSaf(context, treeUri, carpetas)

        val archivoExistenteId = buscarHijoSaf(context, treeUri, docIdCarpeta, nombreArchivo, soloDirectorios = false)
        val archivoUri = if (archivoExistenteId != null) {
            DocumentsContract.buildDocumentUriUsingTree(treeUri, archivoExistenteId)
        } else {
            val padreUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docIdCarpeta)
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
