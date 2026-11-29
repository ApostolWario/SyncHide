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
import com.ea.synchide.datos.PreferenciasSeguras
import com.ea.synchide.datos.RegistroArchivo
import com.ea.synchide.datos.ResultadoSincronizacion
import com.ea.synchide.nube.ClienteGoogleDrive
import com.ea.synchide.nube.OAuthGoogle
import com.ea.synchide.widget.WidgetAcceso
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Motor central que compara los directorios SAF locales con el índice SQLite
 * y sube los archivos nuevos o modificados a Google Drive.
 */
object MotorSincronizacion {

    const val ACCION_ACTUALIZAR_UI = "com.ea.synchide.ACCION_ACTUALIZAR_UI"

    private val enEjecucion = AtomicBoolean(false)

    fun estaSincronizando(): Boolean = enEjecucion.get()

    /**
     * Sincroniza todas las carpetas activas (manual o programada).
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

            if (!prefs.estaConectadoGoogle()) {
                val msg = "Conecta una cuenta de Google antes de sincronizar."
                if (origen != "Caliente") db.registrarEvento("AVISO", msg)
                return ResultadoSincronizacion(errores = 1, mensaje = msg)
            }

            val falloRestriccion = comprobarRestricciones(appCtx, prefs, ignorarRestricciones)
            if (falloRestriccion != null) {
                if (origen != "Caliente") db.registrarEvento("OMITIDO", "[$origen] $falloRestriccion")
                return ResultadoSincronizacion(mensaje = falloRestriccion)
            }

            val token = OAuthGoogle(appCtx).obtenerTokenValido()
            val drive = ClienteGoogleDrive(token)
            val idRaiz = drive.asegurarCarpeta(prefs.nombreCarpetaRaizDrive, null)

            var totalSubidos = 0
            var totalActualizados = 0
            var totalOmitidos = 0
            var totalErrores = 0

            for (carpeta in carpetas) {
                try {
                    val res = procesarCarpeta(appCtx, db, drive, idRaiz, carpeta)
                    totalSubidos += res.subidos
                    totalActualizados += res.actualizados
                    totalOmitidos += res.omitidos
                    totalErrores += res.errores
                } catch (e: Exception) {
                    totalErrores++
                    val detalle = e.message ?: "Error desconocido"
                    db.actualizarResultadoCarpeta(
                        id = carpeta.id,
                        ultimaSync = System.currentTimeMillis(),
                        archivosSubidos = db.contarArchivosCarpeta(carpeta.id),
                        estadoUltimo = "Error: ${detalle.take(60)}"
                    )
                    db.registrarEvento("ERROR", "[$origen] ${carpeta.nombreMostrar}: $detalle")
                }
            }

            val resumen = buildString {
                append("Subidos: ").append(totalSubidos)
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
            val msg = e.message ?: "Error inesperado durante la sincronización."
            db.registrarEvento("ERROR", "[$origen] $msg")
            notificarCambiosUi(appCtx)
            return ResultadoSincronizacion(errores = 1, mensaje = msg)
        } finally {
            enEjecucion.set(false)
        }
    }

    private fun procesarCarpeta(
        context: Context,
        db: BaseDatosSync,
        drive: ClienteGoogleDrive,
        idRaizDrive: String,
        carpeta: CarpetaSincronizacion
    ): ResultadoSincronizacion {
        val treeUri = Uri.parse(carpeta.uriArbol)
        val archivosLocales = ExploradorSaf.listarArchivos(context, treeUri, carpeta.incluirSubcarpetas)
        val indicePrevio = db.obtenerMapaArchivosPorCarpeta(carpeta.id)

        val pendientes = archivosLocales.filter { local ->
            val reg = indicePrevio[local.rutaRelativa]
            reg == null ||
                reg.tamano != local.tamano ||
                (local.ultimaModificacion > 0L && reg.ultimaModificacion != local.ultimaModificacion)
        }

        if (pendientes.isEmpty()) {
            val totalIndexados = db.contarArchivosCarpeta(carpeta.id)
            db.actualizarResultadoCarpeta(
                id = carpeta.id,
                ultimaSync = System.currentTimeMillis(),
                archivosSubidos = totalIndexados,
                estadoUltimo = "Al día ($totalIndexados archivos)"
            )
            return ResultadoSincronizacion(omitidos = archivosLocales.size)
        }

        val idCarpetaDestino = drive.asegurarCarpeta(carpeta.carpetaRemota, idRaizDrive)
        var subidos = 0
        var actualizados = 0
        var errores = 0

        for (archivo in pendientes) {
            val previo = indicePrevio[archivo.rutaRelativa]
            try {
                val idPadreFinal = drive.asegurarRutaSubcarpetas(archivo.subcarpetaRelativa, idCarpetaDestino)
                val idRemoto = drive.subirOActualizarArchivo(
                    nombre = archivo.nombre,
                    mimeType = archivo.mimeType,
                    idCarpetaPadre = idPadreFinal,
                    idRemotoExistente = previo?.idRemotoDrive,
                    tamanoBytes = archivo.tamano,
                    abrirEntrada = { context.contentResolver.openInputStream(archivo.uriDocumento) }
                )

                db.guardarRegistroArchivo(
                    RegistroArchivo(
                        carpetaId = carpeta.id,
                        uriDocumento = archivo.uriDocumento.toString(),
                        rutaRelativa = archivo.rutaRelativa,
                        nombre = archivo.nombre,
                        tamano = archivo.tamano,
                        ultimaModificacion = archivo.ultimaModificacion,
                        idRemotoDrive = idRemoto,
                        fechaSubida = System.currentTimeMillis(),
                        estado = "OK"
                    )
                )
                if (previo == null) subidos++ else actualizados++
            } catch (e: Exception) {
                errores++
                db.registrarEvento("ERROR", "Archivo '${archivo.nombre}': ${e.message ?: "fallo"}")
            }
        }

        val totalIndexados = db.contarArchivosCarpeta(carpeta.id)
        val estadoTexto = if (errores > 0) {
            "Parcial (+${subidos + actualizados}, $errores err.)"
        } else {
            "Sincronizada (+${subidos + actualizados})"
        }
        db.actualizarResultadoCarpeta(
            id = carpeta.id,
            ultimaSync = System.currentTimeMillis(),
            archivosSubidos = totalIndexados,
            estadoUltimo = estadoTexto
        )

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
        val tieneInternet = capacidades?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        if (!tieneInternet) {
            return "Sin conexión a Internet."
        }
        if (!ignorarRestricciones && prefs.soloWifi) {
            val esWifi = capacidades?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            if (!esWifi) {
                return "En espera de red Wi-Fi según la configuración."
            }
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
