package com.ea.synchide.red

import android.content.Context
import com.ea.synchide.datos.BaseDatosSync
import com.ea.synchide.datos.CarpetaRemotaCliente
import com.ea.synchide.datos.DireccionSync
import com.ea.synchide.datos.DispositivoConfianza
import com.ea.synchide.datos.EntradaRemota
import com.ea.synchide.datos.PreferenciasSeguras
import com.ea.synchide.datos.RolRemoto
import com.ea.synchide.sincronizacion.MotorSincronizacion
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Información de archivo remoto para streaming HTTP por rangos.
 */
data class InfoArchivoRemoto(
    val nombre: String,
    val tamano: Long,
    val ultimaModificacion: Long,
    val mimeType: String
)

data class RespuestaDirectorioRemoto(
    val rutaActual: String,
    val estaSincronizadaActual: Boolean,
    val entradas: List<EntradaRemota>
)

data class ResultadoRenombradoRemoto(
    val nuevaRuta: String,
    val nuevoNombre: String,
    val mimeType: String
)

data class ResultadoDescargaRemota(
    val bytes: Long,
    val ubicacion: String
)

data class ResultadoDisparoSyncRemota(
    val iniciada: Boolean,
    val sesionId: Long
)

data class EstadoSyncRemota(
    val enCurso: Boolean,
    val indeterminado: Boolean,
    val porcentaje: Int,
    val procesados: Int,
    val totalArchivos: Int,
    val archivoActual: String,
    val detalle: String,
    val cancelando: Boolean,
    val sesionId: Long,
    val ultimoResumen: String,
    val ultimosSubidos: Int,
    val ultimosActualizados: Int,
    val ultimosErrores: Int,
    val ultimoCancelado: Boolean
)

/**
 * Cliente TCP local cifrado para:
 * - Vincular como Cliente con un Servidor (PAIR)
 * - Enviar archivos Cliente→Servidor (UPLOAD_FILE) y Servidor→Cliente (PUSH_FILE_TO_CLIENT)
 * - Gestionar carpetas remotas del Cliente desde el Servidor
 * - Explorar directorios, obtener miniaturas y hacer streaming por rangos de fotos/vídeos.
 */
object ClienteSyncLan {

    private const val TIMEOUT_CONEXION_MS = 8_000
    private const val TIMEOUT_LECTURA_MS = 60_000

    @Volatile
    private var socketTransferenciaActivo: Socket? = null

    fun cancelarTransferenciaActiva() {
        val s = socketTransferenciaActivo
        socketTransferenciaActivo = null
        try {
            s?.close()
        } catch (_: Exception) {
        }
    }

    /**
     * Quien introduce el código adopta el rol CLIENTE y guarda al dispositivo remoto como SERVIDOR.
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
            val nombreRemoto = respuesta.optString("nombre", "Servidor SyncHide")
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
                rolRemoto = RolRemoto.SERVIDOR,
                activo = true,
                fechaVinculacion = System.currentTimeMillis(),
                ultimaConexion = System.currentTimeMillis()
            )
            BaseDatosSync.obtener(context).guardarDispositivoConfianza(dispositivo)
            BaseDatosSync.obtener(context).registrarEvento(
                "RED",
                "Vinculado como Cliente con el Servidor «$nombreRemoto» (${ip.trim()}:$puertoRemoto)."
            )
            return dispositivo
        }
    }

    fun probarConexion(context: Context, peer: DispositivoConfianza): String {
        return try {
            val resp = ejecutarSolicitudJson(context, peer, "PING", "")
            if (resp.optString("estado") != "PONG") {
                GestorVinculacion.registrarEstadoConexion(peer.idDispositivo, false)
                throw IllegalStateException(resp.optString("mensaje", "El dispositivo rechazó la conexión."))
            }
            val nombre = resp.optString("nombre", peer.nombre)
            val db = BaseDatosSync.obtener(context)
            db.actualizarDireccionDispositivo(peer.idDispositivo, peer.ultimaIp, peer.puerto, nombre)
            db.marcarUltimaConexionDispositivo(peer.idDispositivo)
            GestorVinculacion.registrarEstadoConexion(peer.idDispositivo, true)
            "Conectado con $nombre (${peer.rolRemoto.etiqueta} · ${peer.ultimaIp})"
        } catch (e: Exception) {
            GestorVinculacion.registrarEstadoConexion(peer.idDispositivo, false)
            throw e
        }
    }

    /**
     * Comprueba de forma rápida y silenciosa si un dispositivo vinculado responde a un PING TCP
     * autenticado, actualizando su estado de presencia en [GestorVinculacion] sin añadir ruido al log.
     */
    fun comprobarEnLineaRapido(
        context: Context,
        peer: DispositivoConfianza,
        timeoutMs: Int = 1_500
    ): Boolean {
        if (peer.ultimaIp.isBlank() || peer.puerto <= 0) {
            GestorVinculacion.registrarEstadoConexion(peer.idDispositivo, false)
            return false
        }
        return try {
            val resp = ejecutarSolicitudJson(
                context = context,
                peer = peer,
                accion = "PING",
                extraFirma = "",
                timeoutConexionMs = timeoutMs,
                timeoutLecturaMs = timeoutMs
            )
            val ok = resp.optString("estado") == "PONG"
            if (ok) {
                val nombre = resp.optString("nombre", peer.nombre)
                if (nombre.isNotBlank() && nombre != peer.nombre) {
                    BaseDatosSync.obtener(context).actualizarDireccionDispositivo(
                        peer.idDispositivo,
                        peer.ultimaIp,
                        peer.puerto,
                        nombre
                    )
                }
            }
            GestorVinculacion.registrarEstadoConexion(peer.idDispositivo, ok)
            ok
        } catch (_: Exception) {
            GestorVinculacion.registrarEstadoConexion(peer.idDispositivo, false)
            false
        }
    }

    /**
     * Envía un archivo desde el Cliente hacia el Servidor (UPLOAD_FILE).
     */
    fun subirArchivoAServidor(
        context: Context,
        servidor: DispositivoConfianza,
        carpetaRemota: String,
        rutaRelativa: String,
        mimeType: String,
        tamano: Long,
        ultimaModificacion: Long,
        abrirEntrada: () -> InputStream?,
        estaCancelado: () -> Boolean = { false },
        alAvanzarBytes: ((Long) -> Unit)? = null,
        indiceArchivo: Int = 0,
        totalArchivos: Int = 0
    ) {
        enviarArchivoGenerico(
            context = context,
            peer = servidor,
            accion = "UPLOAD_FILE",
            carpetaRemota = carpetaRemota,
            rutaRelativa = rutaRelativa,
            mimeType = mimeType,
            tamano = tamano,
            ultimaModificacion = ultimaModificacion,
            abrirEntrada = abrirEntrada,
            estaCancelado = estaCancelado,
            alAvanzarBytes = alAvanzarBytes,
            indiceArchivo = indiceArchivo,
            totalArchivos = totalArchivos
        )
    }

    /**
     * Envía un archivo desde el Servidor hacia un Cliente (PUSH_FILE_TO_CLIENT).
     */
    fun enviarArchivoACliente(
        context: Context,
        cliente: DispositivoConfianza,
        carpetaRemota: String,
        rutaRelativa: String,
        mimeType: String,
        tamano: Long,
        ultimaModificacion: Long,
        abrirEntrada: () -> InputStream?,
        estaCancelado: () -> Boolean = { false },
        alAvanzarBytes: ((Long) -> Unit)? = null
    ) {
        enviarArchivoGenerico(
            context = context,
            peer = cliente,
            accion = "PUSH_FILE_TO_CLIENT",
            carpetaRemota = carpetaRemota,
            rutaRelativa = rutaRelativa,
            mimeType = mimeType,
            tamano = tamano,
            ultimaModificacion = ultimaModificacion,
            abrirEntrada = abrirEntrada,
            estaCancelado = estaCancelado,
            alAvanzarBytes = alAvanzarBytes
        )
    }

    private fun enviarArchivoGenerico(
        context: Context,
        peer: DispositivoConfianza,
        accion: String,
        carpetaRemota: String,
        rutaRelativa: String,
        mimeType: String,
        tamano: Long,
        ultimaModificacion: Long,
        abrirEntrada: () -> InputStream?,
        estaCancelado: () -> Boolean = { false },
        alAvanzarBytes: ((Long) -> Unit)? = null,
        indiceArchivo: Int = 0,
        totalArchivos: Int = 0
    ) {
        if (estaCancelado()) throw TransferenciaCanceladaException()
        val prefs = PreferenciasSeguras(context)
        val claveBytes = CriptoLan.decodificarBase64(peer.claveCompartidaBase64)
        val ts = System.currentTimeMillis()
        val nonce = CriptoLan.codificarBase64(CriptoLan.generarBytesAleatorios(12))
        val extra = "$carpetaRemota|$rutaRelativa|$tamano"
        val firma = CriptoLan.calcularHmac(claveBytes, "$accion|${prefs.idDispositivoLocal}|$ts|$nonce|$extra")
        val puertoLocal = if (ServidorSyncLan.puertoActivo > 0) ServidorSyncLan.puertoActivo else prefs.puertoServidorLan

        val flujoLocal = abrirEntrada()
            ?: throw IllegalStateException("No se pudo leer el archivo local '$rutaRelativa'.")

        flujoLocal.use { input ->
            val socket = Socket()
            socketTransferenciaActivo = socket
            try {
                socket.use { s ->
                    if (estaCancelado()) throw TransferenciaCanceladaException()
                    s.connect(InetSocketAddress(peer.ultimaIp, peer.puerto), TIMEOUT_CONEXION_MS)
                    s.soTimeout = TIMEOUT_LECTURA_MS

                    val salida = DataOutputStream(BufferedOutputStream(s.getOutputStream()))
                    val entrada = DataInputStream(BufferedInputStream(s.getInputStream()))

                    ProtocoloLan.escribirJson(
                        salida,
                        JSONObject().apply {
                            put("accion", accion)
                            put("idDispositivo", prefs.idDispositivoLocal)
                            put("nombre", prefs.nombreDispositivoLocal)
                            put("puerto", puertoLocal)
                            put("carpetaRemota", carpetaRemota)
                            put("rutaRelativa", rutaRelativa)
                            put("mimeType", mimeType)
                            put("tamano", tamano)
                            put("ultimaModificacion", ultimaModificacion)
                            if (totalArchivos > 0) {
                                put("indiceArchivo", indiceArchivo)
                                put("totalArchivos", totalArchivos)
                            }
                            put("timestamp", ts)
                            put("nonce", nonce)
                            put("firma", firma)
                        }
                    )

                    val respReady = ProtocoloLan.leerJson(entrada)
                    if (respReady.optString("estado") != "READY") {
                        throw IllegalStateException(respReady.optString("mensaje", "El destino rechazó el archivo."))
                    }

                    CriptoLan.enviarFlujoCifrado(
                        salida = salida,
                        entradaArchivo = input,
                        claveBytes = claveBytes,
                        estaCancelado = estaCancelado,
                        alAvanzarBytes = alAvanzarBytes
                    )

                    val respFinal = ProtocoloLan.leerJson(entrada)
                    if (respFinal.optString("estado") != "UPLOAD_OK") {
                        throw IllegalStateException(respFinal.optString("mensaje", "Error confirmando la recepción."))
                    }
                }
            } catch (e: TransferenciaCanceladaException) {
                throw e
            } catch (e: Exception) {
                if (estaCancelado()) throw TransferenciaCanceladaException()
                throw e
            } finally {
                if (socketTransferenciaActivo === socket) {
                    socketTransferenciaActivo = null
                }
            }
        }
    }

    // --- Exploración y gestión remota del Cliente desde el Servidor ---

    fun listarDirectorioRemoto(
        context: Context,
        cliente: DispositivoConfianza,
        rutaRelativa: String
    ): RespuestaDirectorioRemoto {
        val resp = ejecutarSolicitudJson(context, cliente, "LIST_DIR", rutaRelativa) {
            put("rutaRelativa", rutaRelativa)
        }
        if (resp.optString("estado") != "DIR_OK") {
            throw IllegalStateException(resp.optString("mensaje", "No se pudo listar el directorio remoto."))
        }
        val arr = resp.optJSONArray("entradas")
        val lista = mutableListOf<EntradaRemota>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                lista.add(
                    EntradaRemota(
                        nombre = o.getString("nombre"),
                        rutaRelativa = o.getString("rutaRelativa"),
                        esDirectorio = o.optBoolean("esDirectorio", false),
                        tamano = o.optLong("tamano", 0L),
                        ultimaModificacion = o.optLong("ultimaModificacion", 0L),
                        mimeType = o.optString("mimeType", "application/octet-stream"),
                        estaSincronizada = o.optBoolean("estaSincronizada", false)
                    )
                )
            }
        }
        return RespuestaDirectorioRemoto(
            rutaActual = resp.optString("rutaActual", rutaRelativa),
            estaSincronizadaActual = resp.optBoolean("estaSincronizadaActual", false),
            entradas = lista
        )
    }

    fun listarCarpetasSyncDeCliente(
        context: Context,
        cliente: DispositivoConfianza
    ): List<CarpetaRemotaCliente> {
        val resp = ejecutarSolicitudJson(context, cliente, "LIST_SYNC_FOLDERS", "")
        if (resp.optString("estado") != "FOLDERS_OK") {
            throw IllegalStateException(resp.optString("mensaje", "No se pudieron consultar las carpetas del cliente."))
        }
        val arr = resp.optJSONArray("carpetas")
        val lista = mutableListOf<CarpetaRemotaCliente>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                lista.add(
                    CarpetaRemotaCliente(
                        id = o.getLong("id"),
                        rutaLocal = o.optString("rutaLocal"),
                        nombreMostrar = o.optString("nombreMostrar"),
                        carpetaRemota = o.optString("carpetaRemota"),
                        direccionSync = DireccionSync.desdeCodigo(o.optString("direccionSync")),
                        modoCaliente = o.optBoolean("modoCaliente", true),
                        activa = o.optBoolean("activa", true),
                        archivosSubidos = o.optInt("archivosSubidos", 0),
                        estadoUltimo = o.optString("estadoUltimo", "")
                    )
                )
            }
        }
        return lista
    }

    fun anadirCarpetaSyncEnCliente(
        context: Context,
        cliente: DispositivoConfianza,
        rutaRelativa: String,
        direccion: DireccionSync = DireccionSync.CLIENTE_A_SERVIDOR
    ) {
        val resp = ejecutarSolicitudJson(
            context,
            cliente,
            "ADD_SYNC_FOLDER",
            "$rutaRelativa|${direccion.codigo}"
        ) {
            put("rutaRelativa", rutaRelativa)
            put("direccionSync", direccion.codigo)
        }
        if (resp.optString("estado") != "OK") {
            throw IllegalStateException(resp.optString("mensaje", "No se pudo añadir la carpeta en el cliente."))
        }
    }

    fun eliminarCarpetaSyncEnCliente(
        context: Context,
        cliente: DispositivoConfianza,
        carpetaId: Long = -1L,
        rutaRelativa: String = ""
    ) {
        val resp = ejecutarSolicitudJson(
            context,
            cliente,
            "REMOVE_SYNC_FOLDER",
            "$carpetaId|$rutaRelativa"
        ) {
            put("carpetaId", carpetaId)
            put("rutaRelativa", rutaRelativa)
        }
        if (resp.optString("estado") != "OK") {
            throw IllegalStateException(resp.optString("mensaje", "No se pudo eliminar la carpeta del cliente."))
        }
    }

    fun cambiarDireccionSyncEnCliente(
        context: Context,
        cliente: DispositivoConfianza,
        carpetaId: Long,
        nuevaDireccion: DireccionSync
    ) {
        val resp = ejecutarSolicitudJson(
            context,
            cliente,
            "SET_SYNC_DIRECTION",
            "$carpetaId|${nuevaDireccion.codigo}"
        ) {
            put("carpetaId", carpetaId)
            put("direccionSync", nuevaDireccion.codigo)
        }
        if (resp.optString("estado") != "OK") {
            throw IllegalStateException(resp.optString("mensaje", "No se pudo cambiar la dirección de sincronización."))
        }
    }

    /**
     * Solicita a un Cliente vinculado que inicie la sincronización de sus carpetas hacia este Servidor.
     */
    fun solicitarSincronizacionACliente(
        context: Context,
        cliente: DispositivoConfianza
    ): ResultadoDisparoSyncRemota {
        val resp = ejecutarSolicitudJson(context, cliente, "TRIGGER_SYNC", "")
        val estado = resp.optString("estado")
        if (estado != "SYNC_STARTED" && estado != "ALREADY_RUNNING") {
            throw IllegalStateException(resp.optString("mensaje", "El cliente rechazó iniciar la sincronización."))
        }
        BaseDatosSync.obtener(context).marcarUltimaConexionDispositivo(cliente.idDispositivo)
        return ResultadoDisparoSyncRemota(
            iniciada = estado == "SYNC_STARTED",
            sesionId = resp.optLong("sesionId", 0L)
        )
    }

    /**
     * Consulta el estado y progreso en tiempo real de la sincronización activa en un Cliente.
     */
    fun consultarEstadoSyncCliente(
        context: Context,
        cliente: DispositivoConfianza
    ): EstadoSyncRemota {
        val resp = ejecutarSolicitudJson(context, cliente, "GET_SYNC_STATUS", "")
        if (resp.optString("estado") != "SYNC_STATUS_OK") {
            throw IllegalStateException(resp.optString("mensaje", "No se pudo consultar el progreso del cliente."))
        }
        return EstadoSyncRemota(
            enCurso = resp.optBoolean("enCurso", false),
            indeterminado = resp.optBoolean("indeterminado", true),
            porcentaje = resp.optInt("porcentaje", 0),
            procesados = resp.optInt("procesados", 0),
            totalArchivos = resp.optInt("totalArchivos", 0),
            archivoActual = resp.optString("archivoActual", ""),
            detalle = resp.optString("detalle", ""),
            cancelando = resp.optBoolean("cancelando", false),
            sesionId = resp.optLong("sesionId", 0L),
            ultimoResumen = resp.optString("ultimoResumen", ""),
            ultimosSubidos = resp.optInt("ultimosSubidos", 0),
            ultimosActualizados = resp.optInt("ultimosActualizados", 0),
            ultimosErrores = resp.optInt("ultimosErrores", 0),
            ultimoCancelado = resp.optBoolean("ultimoCancelado", false)
        )
    }

    /**
     * Solicita la cancelación cooperativa de la sincronización en curso en un Cliente.
     */
    fun cancelarSyncEnCliente(
        context: Context,
        cliente: DispositivoConfianza
    ) {
        val resp = ejecutarSolicitudJson(context, cliente, "CANCEL_SYNC", "")
        if (resp.optString("estado") != "CANCEL_OK") {
            throw IllegalStateException(resp.optString("mensaje", "No se pudo cancelar en el cliente."))
        }
    }

    fun eliminarArchivoRemoto(
        context: Context,
        cliente: DispositivoConfianza,
        rutaRelativa: String
    ) {
        val resp = ejecutarSolicitudJson(context, cliente, "DELETE_FILE", rutaRelativa) {
            put("rutaRelativa", rutaRelativa)
        }
        if (resp.optString("estado") != "OK") {
            throw IllegalStateException(resp.optString("mensaje", "No se pudo eliminar el archivo remoto."))
        }
    }

    fun renombrarArchivoRemoto(
        context: Context,
        cliente: DispositivoConfianza,
        rutaRelativa: String,
        nuevoNombre: String
    ): ResultadoRenombradoRemoto {
        val limpio = nuevoNombre.trim()
        require(limpio.isNotEmpty()) { "El nuevo nombre no puede estar vacío." }
        val resp = ejecutarSolicitudJson(context, cliente, "RENAME_FILE", "$rutaRelativa|$limpio") {
            put("rutaRelativa", rutaRelativa)
            put("nuevoNombre", limpio)
        }
        if (resp.optString("estado") != "RENAME_OK") {
            throw IllegalStateException(resp.optString("mensaje", "No se pudo renombrar el elemento remoto."))
        }
        return ResultadoRenombradoRemoto(
            nuevaRuta = resp.optString("nuevaRuta", rutaRelativa),
            nuevoNombre = resp.optString("nuevoNombre", limpio),
            mimeType = resp.optString("mimeType", "application/octet-stream")
        )
    }

    /**
     * Descarga cifradamente un archivo completo desde el Cliente y lo guarda en la carpeta de recepción
     * del Servidor (`<Recepción>/<NombreCliente>/Descargas/<nombre>`).
     */
    fun descargarArchivoRemoto(
        context: Context,
        cliente: DispositivoConfianza,
        rutaRelativa: String
    ): ResultadoDescargaRemota {
        val info = obtenerInfoArchivoRemoto(context, cliente, rutaRelativa)
        val (bytes, ubicacion) = ServidorSyncLan.guardarArchivoDescargado(
            context = context,
            nombreCliente = cliente.nombre,
            nombreArchivo = info.nombre,
            mimeType = info.mimeType,
            ultimaModificacion = info.ultimaModificacion
        ) { destino ->
            descargarRangoAFlujo(
                context = context,
                cliente = cliente,
                rutaRelativa = rutaRelativa,
                offset = 0L,
                longitud = info.tamano,
                destino = destino
            )
        }
        val db = BaseDatosSync.obtener(context)
        db.marcarUltimaConexionDispositivo(cliente.idDispositivo)
        db.registrarEvento("DESCARGA", "${cliente.nombre} → ${info.nombre} (${bytes / 1024L} KB)")
        MotorSincronizacion.notificarCambiosUi(context)
        return ResultadoDescargaRemota(bytes = bytes, ubicacion = ubicacion)
    }

    fun obtenerMiniaturaRemota(
        context: Context,
        cliente: DispositivoConfianza,
        rutaRelativa: String
    ): ByteArray? {
        val resp = ejecutarSolicitudJson(context, cliente, "GET_THUMBNAIL", rutaRelativa) {
            put("rutaRelativa", rutaRelativa)
        }
        if (resp.optString("estado") != "THUMB_OK") return null
        val cifrado = CriptoLan.decodificarBase64(resp.getString("datosCifrados"))
        val claveBytes = CriptoLan.decodificarBase64(cliente.claveCompartidaBase64)
        return CriptoLan.descifrarBloqueGcm(claveBytes, cifrado)
    }

    fun obtenerInfoArchivoRemoto(
        context: Context,
        cliente: DispositivoConfianza,
        rutaRelativa: String
    ): InfoArchivoRemoto {
        val resp = ejecutarSolicitudJson(context, cliente, "GET_FILE_INFO", rutaRelativa) {
            put("rutaRelativa", rutaRelativa)
        }
        if (resp.optString("estado") != "INFO_OK") {
            throw IllegalStateException(resp.optString("mensaje", "No se pudo consultar el archivo remoto."))
        }
        return InfoArchivoRemoto(
            nombre = resp.optString("nombre", rutaRelativa.substringAfterLast('/')),
            tamano = resp.optLong("tamano", 0L),
            ultimaModificacion = resp.optLong("ultimaModificacion", 0L),
            mimeType = resp.optString("mimeType", "application/octet-stream")
        )
    }

    /**
     * Descarga en streaming un rango de bytes cifrado desde el Cliente y lo escribe descifrado en [destino].
     */
    fun descargarRangoAFlujo(
        context: Context,
        cliente: DispositivoConfianza,
        rutaRelativa: String,
        offset: Long,
        longitud: Long,
        destino: OutputStream
    ): Long {
        val prefs = PreferenciasSeguras(context)
        val claveBytes = CriptoLan.decodificarBase64(cliente.claveCompartidaBase64)
        val ts = System.currentTimeMillis()
        val nonce = CriptoLan.codificarBase64(CriptoLan.generarBytesAleatorios(12))
        val extra = "$rutaRelativa|$offset|$longitud"
        val firma = CriptoLan.calcularHmac(claveBytes, "GET_FILE_RANGE|${prefs.idDispositivoLocal}|$ts|$nonce|$extra")
        val puertoLocal = if (ServidorSyncLan.puertoActivo > 0) ServidorSyncLan.puertoActivo else prefs.puertoServidorLan

        Socket().use { socket ->
            socket.connect(InetSocketAddress(cliente.ultimaIp, cliente.puerto), TIMEOUT_CONEXION_MS)
            socket.soTimeout = TIMEOUT_LECTURA_MS

            val salida = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
            val entrada = DataInputStream(BufferedInputStream(socket.getInputStream()))

            ProtocoloLan.escribirJson(
                salida,
                JSONObject().apply {
                    put("accion", "GET_FILE_RANGE")
                    put("idDispositivo", prefs.idDispositivoLocal)
                    put("nombre", prefs.nombreDispositivoLocal)
                    put("puerto", puertoLocal)
                    put("rutaRelativa", rutaRelativa)
                    put("offset", offset)
                    put("longitud", longitud)
                    put("timestamp", ts)
                    put("nonce", nonce)
                    put("firma", firma)
                }
            )

            val resp = ProtocoloLan.leerJson(entrada)
            if (resp.optString("estado") != "RANGE_OK") {
                throw IllegalStateException(resp.optString("mensaje", "Error en streaming remoto."))
            }

            return CriptoLan.recibirFlujoCifrado(entrada, destino, claveBytes)
        }
    }

    private fun ejecutarSolicitudJson(
        context: Context,
        peer: DispositivoConfianza,
        accion: String,
        extraFirma: String,
        timeoutConexionMs: Int = TIMEOUT_CONEXION_MS,
        timeoutLecturaMs: Int = 25_000,
        rellenarCampos: JSONObject.() -> Unit = {}
    ): JSONObject {
        val prefs = PreferenciasSeguras(context)
        val claveBytes = CriptoLan.decodificarBase64(peer.claveCompartidaBase64)
        val ts = System.currentTimeMillis()
        val nonce = CriptoLan.codificarBase64(CriptoLan.generarBytesAleatorios(12))
        val firma = CriptoLan.calcularHmac(claveBytes, "$accion|${prefs.idDispositivoLocal}|$ts|$nonce|$extraFirma")
        val puertoLocal = if (ServidorSyncLan.puertoActivo > 0) ServidorSyncLan.puertoActivo else prefs.puertoServidorLan

        Socket().use { socket ->
            socket.connect(InetSocketAddress(peer.ultimaIp, peer.puerto), timeoutConexionMs)
            socket.soTimeout = timeoutLecturaMs

            val salida = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
            val entrada = DataInputStream(BufferedInputStream(socket.getInputStream()))

            val req = JSONObject().apply {
                put("accion", accion)
                put("idDispositivo", prefs.idDispositivoLocal)
                put("nombre", prefs.nombreDispositivoLocal)
                put("puerto", puertoLocal)
                put("timestamp", ts)
                put("nonce", nonce)
                put("firma", firma)
                rellenarCampos()
            }
            ProtocoloLan.escribirJson(salida, req)
            return ProtocoloLan.leerJson(entrada)
        }
    }
}
