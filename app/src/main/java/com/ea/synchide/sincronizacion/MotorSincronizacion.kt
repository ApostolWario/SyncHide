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
import com.ea.synchide.datos.DispositivoConfianza
import com.ea.synchide.datos.PreferenciasSeguras
import com.ea.synchide.datos.RegistroArchivo
import com.ea.synchide.datos.ResultadoSincronizacion
import com.ea.synchide.red.ClienteSyncLan
import com.ea.synchide.red.DescubridorLan
import com.ea.synchide.widget.WidgetAcceso
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Motor central que compara los directorios SAF locales con el índice SQLite
 * y transfiere los archivos nuevos o modificados (cifrados con AES-256-GCM)
 * hacia todos los dispositivos SyncHide de confianza activos en la red local Wi-Fi.
 */
object MotorSincronizacion {

    const val ACCION_ACTUALIZAR_UI = "com.ea.synchide.ACCION_ACTUALIZAR_UI"

    private val enEjecucion = AtomicBoolean(false)

    fun estaSincronizando(): Boolean = enEjecucion.get()

    /**
     * Sincroniza todas las carpetas activas hacia todos los dispositivos de confianza activos.
     */
    fun sincronizarTodas(
        context: Context,
        origen: String,
        ignorarRestricciones: Boolean = false
    ): ResultadoSincronizacion {
        val db = BaseDatosSync.obtener(context)
        val carpetas = db.listarCarpetasActivas()
        return ejecutarLista(context, carpetas, origen, ignorarRestricciones)
    }

    /**
     * Sincroniza únicamente las carpetas con detección en caliente activa.
     */
    fun sincronizarCarpetasCalientes(context: Context): ResultadoSincronizacion {
        val db = BaseDatosSync.obtener(context)
        val carpetas = db.listarCarpetasCalientes()
        return ejecutarLista(context, carpetas, "Caliente", ignorarRestricciones = false)
    }

    /**
     * Sincroniza una sola carpeta concreta bajo demanda.
     */
    fun sincronizarCarpeta(
        context: Context,
        carpetaId: Long,
        origen: String = "Manual"
    ): ResultadoSincronizacion {
        val db = BaseDatosSync.obtener(context)
        val carpeta = db.obtenerCarpetaPorId(carpetaId)
            ?: return ResultadoSincronizacion(errores = 1, mensaje = "Carpeta no encontrada.")
        return ejecutarLista(context, listOf(carpeta), origen, ignorarRestricciones = true)
    }

    private fun ejecutarLista(
        context: Context,
        carpetas: List<CarpetaSincronizacion>,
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
            if (carpetas.isEmpty()) {
                return ResultadoSincronizacion(mensaje = "No hay carpetas activas configuradas.")
            }

            val peers = db.listarDispositivosConfianzaActivos()
            if (peers.isEmpty()) {
                val msg = "Vincula al menos un dispositivo SyncHide de confianza en Red Wi-Fi."
                if (origen != "Caliente") db.registrarEvento("AVISO", msg)
                return ResultadoSincronizacion(errores = 1, mensaje = msg)
            }

            val falloRestriccion = comprobarRestricciones(appCtx, prefs, ignorarRestricciones)
            if (falloRestriccion != null) {
                if (origen != "Caliente") db.registrarEvento("OMITIDO", "[$origen] $falloRestriccion")
                return ResultadoSincronizacion(mensaje = falloRestriccion)
            }

            // Sonda rápida UDP para refrescar direcciones IP en la Wi-Fi antes de conectar
            DescubridorLan.enviarSondaUdp(appCtx)

            var totalSubidos = 0
            var totalActualizados = 0
            var totalOmitidos = 0
            var totalErrores = 0

            for (carpeta in carpetas) {
                val treeUri = Uri.parse(carpeta.uriArbol)
                val archivosLocales = try {
                    ExploradorSaf.listarArchivos(appCtx, treeUri, carpeta.incluirSubcarpetas)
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

                for (peerBase in peers) {
                    val peer = db.obtenerDispositivoPorIdRemoto(peerBase.idDispositivo) ?: peerBase
                    try {
                        val res = sincronizarCarpetaConPeer(appCtx, db, carpeta, archivosLocales, peer)
                        subidosCarpeta += res.subidos
                        actualizadosCarpeta += res.actualizados
                        totalOmitidos += res.omitidos
                        erroresCarpeta += res.errores
                    } catch (e: Exception) {
                        erroresCarpeta++
                        val detalle = e.message ?: "Sin respuesta en ${peer.ultimaIp}"
                        db.registrarEvento(
                            "ERROR",
                            "[$origen] ${carpeta.nombreMostrar} → ${peer.nombre}: $detalle"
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
                    erroresCarpeta > 0 -> "Dispositivo no accesible ($erroresCarpeta err.)"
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

    private fun sincronizarCarpetaConPeer(
        context: Context,
        db: BaseDatosSync,
        carpeta: CarpetaSincronizacion,
        archivosLocales: List<ArchivoLocalSaf>,
        peer: DispositivoConfianza
    ): ResultadoSincronizacion {
        val indicePrevio = db.obtenerMapaArchivosPorCarpetaYPeer(carpeta.id, peer.idDispositivo)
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
                ClienteSyncLan.subirArchivo(
                    context = context,
                    peer = peer,
                    carpetaRemota = carpeta.carpetaRemota,
                    rutaRelativa = archivo.rutaRelativa,
                    mimeType = archivo.mimeType,
                    tamano = archivo.tamano,
                    abrirEntrada = { context.contentResolver.openInputStream(archivo.uriDocumento) }
                )

                db.guardarRegistroArchivo(
                    RegistroArchivo(
                        carpetaId = carpeta.id,
                        idDispositivoDestino = peer.idDispositivo,
                        uriDocumento = archivo.uriDocumento.toString(),
                        rutaRelativa = archivo.rutaRelativa,
                        nombre = archivo.nombre,
                        tamano = archivo.tamano,
                        ultimaModificacion = archivo.ultimaModificacion,
                        fechaSubida = System.currentTimeMillis(),
                        estado = "OK"
                    )
                )
                db.marcarUltimaConexionDispositivo(peer.idDispositivo)
                if (previo == null) subidos++ else actualizados++
            } catch (e: Exception) {
                errores++
                db.registrarEvento("ERROR", "Archivo '${archivo.nombre}' → ${peer.nombre}: ${e.message ?: "fallo"}")
                // Si el peer no responde por red, evitar reintentar todos los demás archivos de golpe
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
