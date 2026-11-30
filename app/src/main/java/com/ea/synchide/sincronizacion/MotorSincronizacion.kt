package com.ea.synchide.sincronizacion

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import com.ea.synchide.datos.BaseDatosSync
import com.ea.synchide.datos.CarpetaSincronizacion
import com.ea.synchide.datos.DireccionSync
import com.ea.synchide.datos.DispositivoConfianza
import com.ea.synchide.datos.PreferenciasSeguras
import com.ea.synchide.datos.ProgresoSincronizacion
import com.ea.synchide.datos.RegistroArchivo
import com.ea.synchide.datos.ResultadoSincronizacion
import com.ea.synchide.red.ClienteSyncLan
import com.ea.synchide.red.DescubridorLan
import com.ea.synchide.red.ProtocoloLan
import com.ea.synchide.red.ServidorSyncLan
import com.ea.synchide.red.TransferenciaCanceladaException
import com.ea.synchide.widget.WidgetAcceso
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Motor central de sincronización local Wi-Fi:
 * - Como Cliente: sube carpetas en modo CLIENTE_A_SERVIDOR o BIDIRECCIONAL hacia sus Servidores vinculados.
 * - Como Servidor: envía carpetas en modo SERVIDOR_A_CLIENTE o BIDIRECCIONAL desde
 *   <Recepción>/<NombreCliente>/<Carpeta> hacia sus Clientes vinculados.
 * - Soporta progreso en tiempo real, cancelación cooperativa inmediata, filtros de exclusión
 *   por comodines/directorios y registro individual de cada archivo sincronizado.
 */
object MotorSincronizacion {

    const val ACCION_ACTUALIZAR_UI = "com.ea.synchide.ACCION_ACTUALIZAR_UI"
    const val ACCION_PROGRESO_SYNC = "com.ea.synchide.ACCION_PROGRESO_SYNC"

    private const val INTERVALO_MIN_BROADCAST_MS = 180L

    private val enEjecucion = AtomicBoolean(false)
    private val cancelacionSolicitada = AtomicBoolean(false)

    @Volatile
    var progresoActual: ProgresoSincronizacion = ProgresoSincronizacion()
        private set

    @Volatile
    private var ultimoBroadcastProgresoMs: Long = 0L

    fun estaSincronizando(): Boolean = enEjecucion.get()

    fun solicitarCancelacion(context: Context) {
        if (!enEjecucion.get()) return
        cancelacionSolicitada.set(true)
        emitirProgreso(
            context.applicationContext,
            progresoActual.copy(
                enCurso = true,
                cancelando = true,
                detalle = "Cancelando sincronización…"
            ),
            forzar = true
        )
        ClienteSyncLan.cancelarTransferenciaActiva()
    }

    /**
     * Ejecuta sincronización completa:
     * - Si este dispositivo tiene Servidores vinculados, sube sus carpetas activas hacia ellos.
     * - Si este dispositivo tiene Clientes vinculados, empuja hacia ellos las carpetas configuradas
     *   como SERVIDOR_A_CLIENTE o BIDIRECCIONAL.
     */
    fun sincronizarTodas(
        context: Context,
        origen: String,
        ignorarRestricciones: Boolean = false
    ): ResultadoSincronizacion {
        val db = BaseDatosSync.obtener(context)
        val carpetas = db.listarCarpetasActivas()
        val servidores = db.listarServidoresActivos()
        val clientes = db.listarClientesActivos()

        if (servidores.isEmpty() && clientes.isEmpty()) {
            val msg = "Vincula un dispositivo SyncHide en Red Wi-Fi antes de sincronizar."
            db.registrarEvento("AVISO", msg)
            return ResultadoSincronizacion(errores = 1, mensaje = msg)
        }

        var subidos = 0
        var actualizados = 0
        var omitidos = 0
        var errores = 0
        var cancelado = false

        if (servidores.isNotEmpty() && carpetas.isNotEmpty()) {
            val rCli = ejecutarClienteAServidor(context, carpetas, servidores, origen, ignorarRestricciones)
            subidos += rCli.subidos
            actualizados += rCli.actualizados
            omitidos += rCli.omitidos
            errores += rCli.errores
            cancelado = rCli.cancelado
        }

        if (!cancelado && clientes.isNotEmpty()) {
            for (cli in clientes) {
                if (cancelado) break
                val rSrv = sincronizarServidorHaciaCliente(context, cli, origen, ignorarRestricciones)
                subidos += rSrv.subidos
                actualizados += rSrv.actualizados
                omitidos += rSrv.omitidos
                errores += rSrv.errores
                if (rSrv.cancelado) cancelado = true
            }
        }

        val resumen = if (cancelado) {
            "Sincronización cancelada (transferidos: ${subidos + actualizados})."
        } else {
            buildString {
                append("Transferidos: ").append(subidos + actualizados)
                if (errores > 0) append(", errores: ").append(errores)
                if (subidos == 0 && actualizados == 0 && errores == 0) append(" (todo al día)")
            }
        }
        return ResultadoSincronizacion(subidos, actualizados, omitidos, errores, resumen, cancelado)
    }

    /**
     * Sincroniza una sola carpeta concreta del Cliente hacia sus Servidores vinculados.
     */
    fun sincronizarCarpeta(
        context: Context,
        carpetaId: Long,
        origen: String = "Manual"
    ): ResultadoSincronizacion {
        val db = BaseDatosSync.obtener(context)
        val carpeta = db.obtenerCarpetaPorId(carpetaId)
            ?: return ResultadoSincronizacion(errores = 1, mensaje = "Carpeta no encontrada.")
        if (carpeta.direccionSync == DireccionSync.SERVIDOR_A_CLIENTE) {
            return ResultadoSincronizacion(
                mensaje = "Esta carpeta está en modo Servidor → Cliente (se sincroniza desde el Servidor)."
            )
        }
        val servidores = db.listarServidoresActivos()
        if (servidores.isEmpty()) {
            return ResultadoSincronizacion(errores = 1, mensaje = "No hay ningún Servidor vinculado.")
        }
        return ejecutarClienteAServidor(context, listOf(carpeta), servidores, origen, ignorarRestricciones = true)
    }

    /**
     * Empuja desde el Servidor hacia un Cliente las carpetas cuya dirección sea
     * SERVIDOR_A_CLIENTE o BIDIRECCIONAL.
     */
    fun sincronizarServidorHaciaCliente(
        context: Context,
        clienteBase: DispositivoConfianza,
        origen: String = "Servidor",
        ignorarRestricciones: Boolean = true
    ): ResultadoSincronizacion {
        if (!enEjecucion.compareAndSet(false, true)) {
            return ResultadoSincronizacion(mensaje = "Ya hay una sincronización en curso.")
        }
        cancelacionSolicitada.set(false)

        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        val db = BaseDatosSync.obtener(appCtx)
        val filtro = FiltroExclusion.desdeTexto(prefs.patronesExcluidos, prefs.directoriosExcluidos)

        emitirProgreso(
            appCtx,
            ProgresoSincronizacion(
                enCurso = true,
                indeterminado = true,
                detalle = "Consultando carpetas de ${clienteBase.nombre}…"
            ),
            forzar = true
        )

        try {
            val fallo = comprobarRestricciones(appCtx, prefs, ignorarRestricciones)
            if (fallo != null) {
                return ResultadoSincronizacion(mensaje = fallo)
            }

            val cliente = db.obtenerDispositivoPorIdRemoto(clienteBase.idDispositivo) ?: clienteBase
            val carpetasRemotas = ClienteSyncLan.listarCarpetasSyncDeCliente(appCtx, cliente)
                .filter {
                    it.activa && (
                        it.direccionSync == DireccionSync.SERVIDOR_A_CLIENTE ||
                            it.direccionSync == DireccionSync.BIDIRECCIONAL
                        )
                }

            if (carpetasRemotas.isEmpty()) {
                return ResultadoSincronizacion(
                    mensaje = "No hay carpetas en modo Servidor → Cliente o Bidireccional para ${cliente.nombre}."
                )
            }

            val tareasEnvio = mutableListOf<Pair<String, ArchivoLocalSaf>>()
            for (carpeta in carpetasRemotas) {
                if (cancelacionSolicitada.get()) break
                val archivosEnServidor = listarArchivosServidorParaCliente(
                    appCtx,
                    cliente.nombre,
                    carpeta.carpetaRemota,
                    filtro
                )
                for (a in archivosEnServidor) {
                    tareasEnvio.add(carpeta.carpetaRemota to a)
                }
            }

            val totalArchivos = tareasEnvio.size
            val totalBytes = tareasEnvio.sumOf { it.second.tamano.coerceAtLeast(1L) }
            var bytesPrevios = 0L
            var enviados = 0
            var errores = 0
            var cancelado = cancelacionSolicitada.get()

            for ((indice, par) in tareasEnvio.withIndex()) {
                if (cancelacionSolicitada.get()) {
                    cancelado = true
                    break
                }
                val (carpetaRemota, archivo) = par
                val tamArchivo = archivo.tamano.coerceAtLeast(1L)

                emitirProgreso(
                    appCtx,
                    ProgresoSincronizacion(
                        enCurso = true,
                        indeterminado = false,
                        porcentaje = calcularPorcentaje(bytesPrevios, totalBytes, indice, totalArchivos),
                        procesados = indice,
                        totalArchivos = totalArchivos,
                        archivoActual = archivo.nombre,
                        detalle = "Enviando a ${cliente.nombre} ($carpetaRemota)",
                        cancelando = cancelacionSolicitada.get()
                    ),
                    forzar = true
                )

                try {
                    ClienteSyncLan.enviarArchivoACliente(
                        context = appCtx,
                        cliente = cliente,
                        carpetaRemota = carpetaRemota,
                        rutaRelativa = archivo.rutaRelativa,
                        mimeType = archivo.mimeType,
                        tamano = archivo.tamano,
                        ultimaModificacion = archivo.ultimaModificacion,
                        abrirEntrada = { ExploradorSaf.abrirEntradaArchivo(appCtx, archivo) },
                        estaCancelado = { cancelacionSolicitada.get() },
                        alAvanzarBytes = { bytesArchivo ->
                            emitirProgreso(
                                appCtx,
                                ProgresoSincronizacion(
                                    enCurso = true,
                                    indeterminado = false,
                                    porcentaje = calcularPorcentaje(
                                        bytesPrevios + bytesArchivo,
                                        totalBytes,
                                        indice,
                                        totalArchivos
                                    ),
                                    procesados = indice,
                                    totalArchivos = totalArchivos,
                                    archivoActual = archivo.nombre,
                                    detalle = "Enviando a ${cliente.nombre} ($carpetaRemota)",
                                    cancelando = cancelacionSolicitada.get()
                                ),
                                forzar = false
                            )
                        }
                    )
                    enviados++
                    bytesPrevios += tamArchivo
                    db.registrarEvento(
                        "ENVIADO",
                        "$carpetaRemota/${archivo.rutaRelativa} → ${cliente.nombre} (${formatearTamanoCorto(archivo.tamano)})"
                    )
                    notificarCambiosUi(appCtx)
                } catch (_: TransferenciaCanceladaException) {
                    cancelado = true
                    break
                } catch (e: Exception) {
                    errores++
                    bytesPrevios += tamArchivo
                    db.registrarEvento("ERROR", "Servidor → ${cliente.nombre} (${archivo.nombre}): ${e.message ?: "fallo"}")
                    if (e is java.net.ConnectException || e is java.net.SocketTimeoutException) break
                }
            }

            val msg = if (cancelado) {
                "Cancelado hacia ${cliente.nombre}: $enviados/$totalArchivos enviado(s)."
            } else {
                "Servidor → ${cliente.nombre}: $enviados archivo(s) enviados" +
                    if (errores > 0) ", $errores error(es)" else ""
            }
            prefs.ultimaSyncGlobal = System.currentTimeMillis()
            prefs.ultimoResumenGlobal = msg
            val tipoFinal = when {
                cancelado -> "CANCELADO"
                errores > 0 -> "AVISO"
                else -> "SYNC"
            }
            db.registrarEvento(tipoFinal, "[$origen] $msg")
            notificarCambiosUi(appCtx)
            return ResultadoSincronizacion(subidos = enviados, errores = errores, mensaje = msg, cancelado = cancelado)
        } catch (e: Exception) {
            val msg = e.message ?: "Error sincronizando hacia ${clienteBase.nombre}."
            db.registrarEvento("ERROR", "[$origen] $msg")
            notificarCambiosUi(appCtx)
            return ResultadoSincronizacion(errores = 1, mensaje = msg)
        } finally {
            finalizarProgreso(appCtx)
        }
    }

    private data class LotePendienteCarpeta(
        val carpeta: CarpetaSincronizacion,
        val totalArchivosLocales: Int,
        val enviosPorServidor: List<Triple<DispositivoConfianza, Map<String, RegistroArchivo>, List<ArchivoLocalSaf>>>
    )

    private fun ejecutarClienteAServidor(
        context: Context,
        carpetas: List<CarpetaSincronizacion>,
        servidores: List<DispositivoConfianza>,
        origen: String,
        ignorarRestricciones: Boolean
    ): ResultadoSincronizacion {
        if (!enEjecucion.compareAndSet(false, true)) {
            return ResultadoSincronizacion(mensaje = "Ya hay una sincronización en curso.")
        }
        cancelacionSolicitada.set(false)

        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        val db = BaseDatosSync.obtener(appCtx)
        val filtro = FiltroExclusion.desdeTexto(prefs.patronesExcluidos, prefs.directoriosExcluidos)

        emitirProgreso(
            appCtx,
            ProgresoSincronizacion(
                enCurso = true,
                indeterminado = true,
                detalle = "Analizando carpetas y filtros…"
            ),
            forzar = true
        )

        try {
            val elegibles = carpetas.filter {
                it.direccionSync == DireccionSync.CLIENTE_A_SERVIDOR ||
                    it.direccionSync == DireccionSync.BIDIRECCIONAL
            }
            if (elegibles.isEmpty()) {
                return ResultadoSincronizacion(mensaje = "No hay carpetas configuradas para enviar al Servidor.")
            }

            val falloRestriccion = comprobarRestricciones(appCtx, prefs, ignorarRestricciones)
            if (falloRestriccion != null) {
                db.registrarEvento("OMITIDO", "[$origen] $falloRestriccion")
                return ResultadoSincronizacion(mensaje = falloRestriccion)
            }

            DescubridorLan.enviarSondaUdp(appCtx)

            var totalSubidos = 0
            var totalActualizados = 0
            var totalOmitidos = 0
            var totalErrores = 0
            var cancelado = false

            // Fase 1: escanear carpetas aplicando exclusiones y calcular total real de pendientes
            val lotes = mutableListOf<LotePendienteCarpeta>()
            var totalPendientesGlobal = 0
            var totalBytesGlobal = 0L

            for (carpeta in elegibles) {
                if (cancelacionSolicitada.get()) {
                    cancelado = true
                    break
                }
                emitirProgreso(
                    appCtx,
                    ProgresoSincronizacion(
                        enCurso = true,
                        indeterminado = true,
                        detalle = "Analizando ${carpeta.nombreMostrar}…",
                        cancelando = cancelacionSolicitada.get()
                    ),
                    forzar = false
                )

                val archivosLocales = try {
                    ExploradorSaf.listarArchivos(
                        context = appCtx,
                        uriOPath = carpeta.uriArbol,
                        incluirSubcarpetas = carpeta.incluirSubcarpetas,
                        filtro = filtro,
                        estaCancelado = { cancelacionSolicitada.get() }
                    )
                } catch (e: Exception) {
                    totalErrores++
                    val err = e.message ?: "No se pudo leer la carpeta local."
                    db.actualizarResultadoCarpeta(
                        id = carpeta.id,
                        ultimaSync = System.currentTimeMillis(),
                        archivosSubidos = db.contarArchivosCarpeta(carpeta.id),
                        estadoUltimo = "Error: ${err.take(55)}"
                    )
                    db.registrarEvento("ERROR", "[$origen] ${carpeta.nombreMostrar}: $err")
                    continue
                }

                if (cancelacionSolicitada.get()) {
                    cancelado = true
                    break
                }

                val enviosSrv = mutableListOf<Triple<DispositivoConfianza, Map<String, RegistroArchivo>, List<ArchivoLocalSaf>>>()
                for (srvBase in servidores) {
                    val srv = db.obtenerDispositivoPorIdRemoto(srvBase.idDispositivo) ?: srvBase
                    val indicePrevio = db.obtenerMapaArchivosPorCarpetaYPeer(carpeta.id, srv.idDispositivo)
                    val pendientes = archivosLocales.filter { local ->
                        val reg = indicePrevio[local.rutaRelativa]
                        reg == null ||
                            reg.tamano != local.tamano ||
                            (local.ultimaModificacion > 0L && reg.ultimaModificacion != local.ultimaModificacion)
                    }
                    totalOmitidos += (archivosLocales.size - pendientes.size)
                    totalPendientesGlobal += pendientes.size
                    totalBytesGlobal += pendientes.sumOf { it.tamano.coerceAtLeast(1L) }
                    enviosSrv.add(Triple(srv, indicePrevio, pendientes))
                }
                lotes.add(LotePendienteCarpeta(carpeta, archivosLocales.size, enviosSrv))
            }

            // Fase 2: transferir con barra determinada, cancelación inmediata y log por archivo
            var procesadosGlobal = 0
            var bytesCompletadosGlobal = 0L

            if (!cancelado) {
                for (lote in lotes) {
                    if (cancelacionSolicitada.get()) {
                        cancelado = true
                        break
                    }
                    val carpeta = lote.carpeta
                    var subidosCarpeta = 0
                    var actualizadosCarpeta = 0
                    var erroresCarpeta = 0

                    for ((srv, indicePrevio, pendientes) in lote.enviosPorServidor) {
                        if (cancelacionSolicitada.get()) {
                            cancelado = true
                            break
                        }
                        for (archivo in pendientes) {
                            if (cancelacionSolicitada.get()) {
                                cancelado = true
                                break
                            }
                            val previo = indicePrevio[archivo.rutaRelativa]
                            val tamArchivo = archivo.tamano.coerceAtLeast(1L)

                            emitirProgreso(
                                appCtx,
                                ProgresoSincronizacion(
                                    enCurso = true,
                                    indeterminado = false,
                                    porcentaje = calcularPorcentaje(
                                        bytesCompletadosGlobal,
                                        totalBytesGlobal,
                                        procesadosGlobal,
                                        totalPendientesGlobal
                                    ),
                                    procesados = procesadosGlobal,
                                    totalArchivos = totalPendientesGlobal,
                                    archivoActual = archivo.nombre,
                                    detalle = "${carpeta.nombreMostrar} → ${srv.nombre}",
                                    cancelando = cancelacionSolicitada.get()
                                ),
                                forzar = true
                            )

                            try {
                                ClienteSyncLan.subirArchivoAServidor(
                                    context = appCtx,
                                    servidor = srv,
                                    carpetaRemota = carpeta.carpetaRemota,
                                    rutaRelativa = archivo.rutaRelativa,
                                    mimeType = archivo.mimeType,
                                    tamano = archivo.tamano,
                                    ultimaModificacion = archivo.ultimaModificacion,
                                    abrirEntrada = { ExploradorSaf.abrirEntradaArchivo(appCtx, archivo) },
                                    estaCancelado = { cancelacionSolicitada.get() },
                                    alAvanzarBytes = { bytesArchivo ->
                                        emitirProgreso(
                                            appCtx,
                                            ProgresoSincronizacion(
                                                enCurso = true,
                                                indeterminado = false,
                                                porcentaje = calcularPorcentaje(
                                                    bytesCompletadosGlobal + bytesArchivo,
                                                    totalBytesGlobal,
                                                    procesadosGlobal,
                                                    totalPendientesGlobal
                                                ),
                                                procesados = procesadosGlobal,
                                                totalArchivos = totalPendientesGlobal,
                                                archivoActual = archivo.nombre,
                                                detalle = "${carpeta.nombreMostrar} → ${srv.nombre}",
                                                cancelando = cancelacionSolicitada.get()
                                            ),
                                            forzar = false
                                        )
                                    }
                                )

                                db.guardarRegistroArchivo(
                                    RegistroArchivo(
                                        carpetaId = carpeta.id,
                                        idDispositivoDestino = srv.idDispositivo,
                                        uriDocumento = archivo.uriDocumento.toString(),
                                        rutaRelativa = archivo.rutaRelativa,
                                        nombre = archivo.nombre,
                                        tamano = archivo.tamano,
                                        ultimaModificacion = archivo.ultimaModificacion,
                                        fechaSubida = System.currentTimeMillis(),
                                        estado = "OK"
                                    )
                                )
                                db.marcarUltimaConexionDispositivo(srv.idDispositivo)
                                if (previo == null) subidosCarpeta++ else actualizadosCarpeta++
                                procesadosGlobal++
                                bytesCompletadosGlobal += tamArchivo

                                val tipoEv = if (previo == null) "SUBIDO" else "ACTUALIZADO"
                                db.registrarEvento(
                                    tipoEv,
                                    "${carpeta.nombreMostrar}/${archivo.rutaRelativa} → ${srv.nombre} (${formatearTamanoCorto(archivo.tamano)})"
                                )
                                notificarCambiosUi(appCtx)
                            } catch (_: TransferenciaCanceladaException) {
                                cancelado = true
                                break
                            } catch (e: Exception) {
                                erroresCarpeta++
                                procesadosGlobal++
                                bytesCompletadosGlobal += tamArchivo
                                db.registrarEvento(
                                    "ERROR",
                                    "Archivo '${archivo.nombre}' → ${srv.nombre}: ${e.message ?: "fallo"}"
                                )
                                if (e is java.net.ConnectException ||
                                    e is java.net.SocketTimeoutException ||
                                    e is java.net.NoRouteToHostException
                                ) {
                                    break
                                }
                            }
                        }
                        if (cancelado) break
                    }

                    totalSubidos += subidosCarpeta
                    totalActualizados += actualizadosCarpeta
                    totalErrores += erroresCarpeta

                    val totalIndexados = db.contarArchivosCarpeta(carpeta.id)
                    val cambiosCarpeta = subidosCarpeta + actualizadosCarpeta
                    val estadoTexto = when {
                        cancelado && cambiosCarpeta > 0 -> "Cancelada (+$cambiosCarpeta)"
                        cancelado -> "Cancelada"
                        erroresCarpeta > 0 && cambiosCarpeta > 0 -> "Parcial (+$cambiosCarpeta, $erroresCarpeta err.)"
                        erroresCarpeta > 0 -> "Servidor no accesible ($erroresCarpeta err.)"
                        cambiosCarpeta > 0 -> "Sincronizada (+$cambiosCarpeta)"
                        else -> "Al día ($totalIndexados archivos)"
                    }
                    db.actualizarResultadoCarpeta(
                        id = carpeta.id,
                        ultimaSync = System.currentTimeMillis(),
                        archivosSubidos = totalIndexados,
                        estadoUltimo = estadoTexto
                    )
                }
            }

            val resumen = if (cancelado) {
                "Cancelada por el usuario ($procesadosGlobal/$totalPendientesGlobal archivos)."
            } else {
                buildString {
                    append("Enviados: ").append(totalSubidos)
                    if (totalActualizados > 0) append(", actualizados: ").append(totalActualizados)
                    if (totalErrores > 0) append(", errores: ").append(totalErrores)
                    if (totalSubidos == 0 && totalActualizados == 0 && totalErrores == 0) {
                        append(" (todo al día)")
                    }
                }
            }

            val ahora = System.currentTimeMillis()
            prefs.ultimaSyncGlobal = ahora
            prefs.ultimoResumenGlobal = resumen
            val tipoFinal = when {
                cancelado -> "CANCELADO"
                totalErrores > 0 -> "AVISO"
                else -> "SYNC"
            }
            db.registrarEvento(tipoFinal, "[$origen] $resumen")

            notificarCambiosUi(appCtx)
            return ResultadoSincronizacion(
                subidos = totalSubidos,
                actualizados = totalActualizados,
                omitidos = totalOmitidos,
                errores = totalErrores,
                mensaje = resumen,
                cancelado = cancelado
            )
        } catch (e: Exception) {
            val msg = e.message ?: "Error inesperado durante la sincronización Wi-Fi."
            db.registrarEvento("ERROR", "[$origen] $msg")
            notificarCambiosUi(appCtx)
            return ResultadoSincronizacion(errores = 1, mensaje = msg)
        } finally {
            finalizarProgreso(appCtx)
        }
    }

    private fun listarArchivosServidorParaCliente(
        context: Context,
        nombreCliente: String,
        carpetaRemota: String,
        filtro: FiltroExclusion
    ): List<ArchivoLocalSaf> {
        val prefs = PreferenciasSeguras(context)
        val uriRecepcion = prefs.uriCarpetaRecepcion
        if (uriRecepcion.isNotBlank()) {
            try {
                val treeUri = Uri.parse(uriRecepcion)
                val clienteSeg = ProtocoloLan.sanitizarSegmento(nombreCliente)
                val carpetaSeg = ProtocoloLan.sanitizarSegmento(carpetaRemota)
                val todos = ExploradorSaf.listarArchivos(
                    context = context,
                    treeUri = treeUri,
                    incluirSubcarpetas = true,
                    filtro = filtro,
                    estaCancelado = { cancelacionSolicitada.get() }
                )
                val prefijo = "$clienteSeg/$carpetaSeg/"
                return todos.filter { it.rutaRelativa.startsWith(prefijo) }
                    .map { it.copy(rutaRelativa = it.rutaRelativa.removePrefix(prefijo)) }
            } catch (_: Exception) {
            }
        }
        val dir = ServidorSyncLan.obtenerDirectorioRecepcionLocal(context, nombreCliente, carpetaRemota)
        return ExploradorSaf.listarArchivosEnDirectorio(
            directorio = dir,
            incluirSubcarpetas = true,
            filtro = filtro,
            estaCancelado = { cancelacionSolicitada.get() }
        )
    }

    private fun calcularPorcentaje(
        bytesActuales: Long,
        totalBytes: Long,
        procesados: Int,
        totalArchivos: Int
    ): Int {
        if (totalBytes > 0L) {
            return ((bytesActuales.coerceIn(0L, totalBytes) * 100L) / totalBytes).toInt().coerceIn(0, 100)
        }
        if (totalArchivos > 0) {
            return ((procesados.coerceIn(0, totalArchivos) * 100) / totalArchivos).coerceIn(0, 100)
        }
        return 0
    }

    private fun formatearTamanoCorto(bytes: Long): String {
        val mb = 1024.0 * 1024.0
        return when {
            bytes >= mb -> String.format("%.1f MB", bytes / mb)
            bytes >= 1024L -> "${bytes / 1024L} KB"
            bytes >= 0L -> "$bytes B"
            else -> "?"
        }
    }

    private fun emitirProgreso(context: Context, estado: ProgresoSincronizacion, forzar: Boolean) {
        progresoActual = estado
        val ahora = System.currentTimeMillis()
        if (!forzar && (ahora - ultimoBroadcastProgresoMs) < INTERVALO_MIN_BROADCAST_MS) {
            return
        }
        ultimoBroadcastProgresoMs = ahora
        val intent = Intent(ACCION_PROGRESO_SYNC).setPackage(context.packageName)
        context.sendBroadcast(intent)
    }

    private fun finalizarProgreso(context: Context) {
        cancelacionSolicitada.set(false)
        enEjecucion.set(false)
        emitirProgreso(context, ProgresoSincronizacion(enCurso = false), forzar = true)
        notificarCambiosUi(context)
    }

    private fun comprobarRestricciones(
        context: Context,
        prefs: PreferenciasSeguras,
        ignorarRestricciones: Boolean
    ): String? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val redActiva = cm?.activeNetwork
        val capacidades = if (redActiva != null) cm.getNetworkCapabilities(redActiva) else null
        val esWifi = capacidades?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        if (!esWifi && (prefs.soloWifi || !ignorarRestricciones)) {
            return "Conéctate a la red Wi-Fi local para sincronizar."
        }
        if (!ignorarRestricciones && prefs.soloCargando) {
            val bateriaIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val estado = bateriaIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val cargando = estado == BatteryManager.BATTERY_STATUS_CHARGING ||
                estado == BatteryManager.BATTERY_STATUS_FULL
            if (!cargando) {
                return "En espera de cargador según la configuración."
            }
        }
        return null
    }

    fun notificarCambiosUi(context: Context) {
        val intent = Intent(ACCION_ACTUALIZAR_UI).setPackage(context.packageName)
        context.sendBroadcast(intent)
        WidgetAcceso.actualizarTodos(context)
    }
}
