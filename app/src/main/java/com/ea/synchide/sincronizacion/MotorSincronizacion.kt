package com.ea.synchide.sincronizacion

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.provider.DocumentsContract
import com.ea.synchide.datos.BaseDatosSync
import com.ea.synchide.datos.CarpetaSincronizacion
import com.ea.synchide.datos.DireccionSync
import com.ea.synchide.datos.DispositivoConfianza
import com.ea.synchide.datos.PreferenciasSeguras
import com.ea.synchide.datos.RegistroArchivo
import com.ea.synchide.datos.ResultadoSincronizacion
import com.ea.synchide.red.ClienteSyncLan
import com.ea.synchide.red.DescubridorLan
import com.ea.synchide.red.ProtocoloLan
import com.ea.synchide.red.ServidorSyncLan
import com.ea.synchide.widget.WidgetAcceso
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Motor central de sincronización local Wi-Fi:
 * - Como Cliente: sube carpetas en modo CLIENTE_A_SERVIDOR o BIDIRECCIONAL hacia sus Servidores vinculados.
 * - Como Servidor: envía carpetas en modo SERVIDOR_A_CLIENTE o BIDIRECCIONAL desde
 *   <Recepción>/<NombreCliente>/<Carpeta> hacia sus Clientes vinculados.
 */
object MotorSincronizacion {

    const val ACCION_ACTUALIZAR_UI = "com.ea.synchide.ACCION_ACTUALIZAR_UI"

    private val enEjecucion = AtomicBoolean(false)

    fun estaSincronizando(): Boolean = enEjecucion.get()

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
            if (origen != "Caliente") db.registrarEvento("AVISO", msg)
            return ResultadoSincronizacion(errores = 1, mensaje = msg)
        }

        var subidos = 0
        var actualizados = 0
        var omitidos = 0
        var errores = 0

        if (servidores.isNotEmpty() && carpetas.isNotEmpty()) {
            val rCli = ejecutarClienteAServidor(context, carpetas, servidores, origen, ignorarRestricciones)
            subidos += rCli.subidos
            actualizados += rCli.actualizados
            omitidos += rCli.omitidos
            errores += rCli.errores
        }

        if (clientes.isNotEmpty()) {
            for (cli in clientes) {
                val rSrv = sincronizarServidorHaciaCliente(context, cli, origen, ignorarRestricciones)
                subidos += rSrv.subidos
                actualizados += rSrv.actualizados
                omitidos += rSrv.omitidos
                errores += rSrv.errores
            }
        }

        val resumen = buildString {
            append("Transferidos: ").append(subidos + actualizados)
            if (errores > 0) append(", errores: ").append(errores)
            if (subidos == 0 && actualizados == 0 && errores == 0) append(" (todo al día)")
        }
        return ResultadoSincronizacion(subidos, actualizados, omitidos, errores, resumen)
    }

    /**
     * Sincroniza únicamente las carpetas del Cliente con detección en caliente activa.
     */
    fun sincronizarCarpetasCalientes(context: Context): ResultadoSincronizacion {
        val db = BaseDatosSync.obtener(context)
        val carpetas = db.listarCarpetasCalientes()
        val servidores = db.listarServidoresActivos()
        if (carpetas.isEmpty() || servidores.isEmpty()) {
            return ResultadoSincronizacion(mensaje = "Sin carpetas calientes o sin servidor vinculado.")
        }
        return ejecutarClienteAServidor(context, carpetas, servidores, "Caliente", ignorarRestricciones = false)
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

        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        val db = BaseDatosSync.obtener(appCtx)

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

            var enviados = 0
            var errores = 0

            for (carpeta in carpetasRemotas) {
                val archivosEnServidor = listarArchivosServidorParaCliente(appCtx, cliente.nombre, carpeta.carpetaRemota)
                for (archivo in archivosEnServidor) {
                    try {
                        ClienteSyncLan.enviarArchivoACliente(
                            context = appCtx,
                            cliente = cliente,
                            carpetaRemota = carpeta.carpetaRemota,
                            rutaRelativa = archivo.rutaRelativa,
                            mimeType = archivo.mimeType,
                            tamano = archivo.tamano,
                            ultimaModificacion = archivo.ultimaModificacion,
                            abrirEntrada = { ExploradorSaf.abrirEntradaArchivo(appCtx, archivo) }
                        )
                        enviados++
                    } catch (e: Exception) {
                        errores++
                        db.registrarEvento("ERROR", "Servidor → ${cliente.nombre} (${archivo.nombre}): ${e.message ?: "fallo"}")
                        if (e is java.net.ConnectException || e is java.net.SocketTimeoutException) break
                    }
                }
            }

            val msg = "Servidor → ${cliente.nombre}: $enviados archivo(s) enviados" +
                if (errores > 0) ", $errores error(es)" else ""
            prefs.ultimaSyncGlobal = System.currentTimeMillis()
            prefs.ultimoResumenGlobal = msg
            db.registrarEvento(if (errores > 0) "AVISO" else "SYNC", "[$origen] $msg")
            notificarCambiosUi(appCtx)
            return ResultadoSincronizacion(subidos = enviados, errores = errores, mensaje = msg)
        } catch (e: Exception) {
            val msg = e.message ?: "Error sincronizando hacia ${clienteBase.nombre}."
            db.registrarEvento("ERROR", "[$origen] $msg")
            notificarCambiosUi(appCtx)
            return ResultadoSincronizacion(errores = 1, mensaje = msg)
        } finally {
            enEjecucion.set(false)
        }
    }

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

        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        val db = BaseDatosSync.obtener(appCtx)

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
                if (origen != "Caliente") db.registrarEvento("OMITIDO", "[$origen] $falloRestriccion")
                return ResultadoSincronizacion(mensaje = falloRestriccion)
            }

            DescubridorLan.enviarSondaUdp(appCtx)

            var totalSubidos = 0
            var totalActualizados = 0
            var totalOmitidos = 0
            var totalErrores = 0

            for (carpeta in elegibles) {
                val archivosLocales = try {
                    ExploradorSaf.listarArchivos(appCtx, carpeta.uriArbol, carpeta.incluirSubcarpetas)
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

                var subidosCarpeta = 0
                var actualizadosCarpeta = 0
                var erroresCarpeta = 0

                for (srvBase in servidores) {
                    val srv = db.obtenerDispositivoPorIdRemoto(srvBase.idDispositivo) ?: srvBase
                    try {
                        val res = sincronizarCarpetaConServidor(appCtx, db, carpeta, archivosLocales, srv)
                        subidosCarpeta += res.subidos
                        actualizadosCarpeta += res.actualizados
                        totalOmitidos += res.omitidos
                        erroresCarpeta += res.errores
                    } catch (e: Exception) {
                        erroresCarpeta++
                        val detalle = e.message ?: "Sin respuesta en ${srv.ultimaIp}"
                        db.registrarEvento(
                            "ERROR",
                            "[$origen] ${carpeta.nombreMostrar} → ${srv.nombre}: $detalle"
                        )
                    }
                }

                totalSubidos += subidosCarpeta
                totalActualizados += actualizadosCarpeta
                totalErrores += erroresCarpeta

                val totalIndexados = db.contarArchivosCarpeta(carpeta.id)
                val cambiosCarpeta = subidosCarpeta + actualizadosCarpeta
                val estadoTexto = when {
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

            val resumen = buildString {
                append("Enviados: ").append(totalSubidos)
                if (totalActualizados > 0) append(", actualizados: ").append(totalActualizados)
                if (totalErrores > 0) append(", errores: ").append(totalErrores)
                if (totalSubidos == 0 && totalActualizados == 0 && totalErrores == 0) {
                    append(" (todo al día)")
                }
            }

            val ahora = System.currentTimeMillis()
            if (totalSubidos > 0 || totalActualizados > 0 || totalErrores > 0 || origen != "Caliente") {
                prefs.ultimaSyncGlobal = ahora
                prefs.ultimoResumenGlobal = resumen
                db.registrarEvento(
                    if (totalErrores > 0) "AVISO" else "SYNC",
                    "[$origen] $resumen"
                )
            }

            notificarCambiosUi(appCtx)
            return ResultadoSincronizacion(
                subidos = totalSubidos,
                actualizados = totalActualizados,
                omitidos = totalOmitidos,
                errores = totalErrores,
                mensaje = resumen
            )
        } catch (e: Exception) {
            val msg = e.message ?: "Error inesperado durante la sincronización Wi-Fi."
            db.registrarEvento("ERROR", "[$origen] $msg")
            notificarCambiosUi(appCtx)
            return ResultadoSincronizacion(errores = 1, mensaje = msg)
        } finally {
            enEjecucion.set(false)
        }
    }

    private fun sincronizarCarpetaConServidor(
        context: Context,
        db: BaseDatosSync,
        carpeta: CarpetaSincronizacion,
        archivosLocales: List<ArchivoLocalSaf>,
        servidor: DispositivoConfianza
    ): ResultadoSincronizacion {
        val indicePrevio = db.obtenerMapaArchivosPorCarpetaYPeer(carpeta.id, servidor.idDispositivo)
        val pendientes = archivosLocales.filter { local ->
            val reg = indicePrevio[local.rutaRelativa]
            reg == null ||
                reg.tamano != local.tamano ||
                (local.ultimaModificacion > 0L && reg.ultimaModificacion != local.ultimaModificacion)
        }

        if (pendientes.isEmpty()) {
            return ResultadoSincronizacion(omitidos = archivosLocales.size)
        }

        var subidos = 0
        var actualizados = 0
        var errores = 0

        for (archivo in pendientes) {
            val previo = indicePrevio[archivo.rutaRelativa]
            try {
                ClienteSyncLan.subirArchivoAServidor(
                    context = context,
                    servidor = servidor,
                    carpetaRemota = carpeta.carpetaRemota,
                    rutaRelativa = archivo.rutaRelativa,
                    mimeType = archivo.mimeType,
                    tamano = archivo.tamano,
                    ultimaModificacion = archivo.ultimaModificacion,
                    abrirEntrada = { ExploradorSaf.abrirEntradaArchivo(context, archivo) }
                )

                db.guardarRegistroArchivo(
                    RegistroArchivo(
                        carpetaId = carpeta.id,
                        idDispositivoDestino = servidor.idDispositivo,
                        uriDocumento = archivo.uriDocumento.toString(),
                        rutaRelativa = archivo.rutaRelativa,
                        nombre = archivo.nombre,
                        tamano = archivo.tamano,
                        ultimaModificacion = archivo.ultimaModificacion,
                        fechaSubida = System.currentTimeMillis(),
                        estado = "OK"
                    )
                )
                db.marcarUltimaConexionDispositivo(servidor.idDispositivo)
                if (previo == null) subidos++ else actualizados++
            } catch (e: Exception) {
                errores++
                db.registrarEvento("ERROR", "Archivo '${archivo.nombre}' → ${servidor.nombre}: ${e.message ?: "fallo"}")
                if (e is java.net.ConnectException || e is java.net.SocketTimeoutException || e is java.net.NoRouteToHostException) {
                    break
                }
            }
        }

        return ResultadoSincronizacion(
            subidos = subidos,
            actualizados = actualizados,
            omitidos = archivosLocales.size - pendientes.size,
            errores = errores
        )
    }

    private fun listarArchivosServidorParaCliente(
        context: Context,
        nombreCliente: String,
        carpetaRemota: String
    ): List<ArchivoLocalSaf> {
        val prefs = PreferenciasSeguras(context)
        val uriRecepcion = prefs.uriCarpetaRecepcion
        if (uriRecepcion.isNotBlank()) {
            try {
                val treeUri = Uri.parse(uriRecepcion)
                val clienteSeg = ProtocoloLan.sanitizarSegmento(nombreCliente)
                val carpetaSeg = ProtocoloLan.sanitizarSegmento(carpetaRemota)
                val todos = ExploradorSaf.listarArchivos(context, treeUri, true)
                val prefijo = "$clienteSeg/$carpetaSeg/"
                return todos.filter { it.rutaRelativa.startsWith(prefijo) }
                    .map { it.copy(rutaRelativa = it.rutaRelativa.removePrefix(prefijo)) }
            } catch (_: Exception) {
            }
        }
        val dir = ServidorSyncLan.obtenerDirectorioRecepcionLocal(context, nombreCliente, carpetaRemota)
        return ExploradorSaf.listarArchivosEnDirectorio(dir, true)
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
