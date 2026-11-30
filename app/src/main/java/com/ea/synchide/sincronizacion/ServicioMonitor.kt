package com.ea.synchide.sincronizacion

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.FileObserver
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.ea.synchide.R
import com.ea.synchide.datos.BaseDatosSync
import com.ea.synchide.datos.PreferenciasSeguras
import com.ea.synchide.red.DescubridorLan
import com.ea.synchide.red.ServidorSyncLan
import com.ea.synchide.seguridad.ActividadDesbloqueo

/**
 * Servicio en primer plano para detección en caliente (ContentObserver + FileObserver +
 * verificación incremental periódica) y subida inmediata de archivos nuevos o modificados.
 */
class ServicioMonitor : Service() {

    private lateinit var hiloTrabajo: HandlerThread
    private lateinit var manejador: Handler

    private val observadoresContenido = mutableListOf<ContentObserver>()
    private val observadoresArchivo = mutableListOf<FileObserver>()

    private val tareaDebouncedSync = Runnable {
        ejecutarBarridoCaliente()
    }

    private val tareaRevisionPeriodica = object : Runnable {
        override fun run() {
            ejecutarBarridoCaliente()
            manejador.postDelayed(this, INTERVALO_RESPALDO_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        hiloTrabajo = HandlerThread("SyncHideMonitor").apply { start() }
        manejador = Handler(hiloTrabajo.looper)
        crearCanalNotificacion()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACCION_DETENER -> {
                PreferenciasSeguras(this).monitorCalienteActivo = false
                BaseDatosSync.obtener(this).registrarEvento("MONITOR", "Detección en caliente detenida.")
                MotorSincronizacion.notificarCambiosUi(this)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACCION_SINCRONIZAR_AHORA -> {
                iniciarPrimerPlano("Sincronizando carpetas…")
                manejador.post {
                    MotorSincronizacion.sincronizarTodas(this, "Manual", ignorarRestricciones = true)
                    actualizarNotificacion(construirTextoEstado())
                }
                return START_STICKY
            }
        }

        iniciarPrimerPlano(construirTextoEstado())
        val prefs = PreferenciasSeguras(this)
        if (prefs.receptorWifiActivo) {
            ServidorSyncLan.iniciar(this)
            DescubridorLan.iniciarBusqueda(this)
        }
        registrarObservadores()
        manejador.removeCallbacks(tareaRevisionPeriodica)
        manejador.postDelayed(tareaDebouncedSync, 2_000L)
        manejador.postDelayed(tareaRevisionPeriodica, INTERVALO_RESPALDO_MS)
        return START_STICKY
    }

    /**
     * En Android 15/16 (API 35+), los servicios dataSync tienen un límite temporal continuo.
     * Al recibir el aviso, detenemos con limpieza y dejamos el respaldo programado en JobScheduler.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        BaseDatosSync.obtener(this).registrarEvento(
            "MONITOR",
            "Límite del sistema para servicio activo alcanzado; se programa continuación automática."
        )
        ProgramadorSync.programarReanudacionRapida(this)
        stopSelf(startId)
    }

    override fun onDestroy() {
        limpiarObservadores()
        manejador.removeCallbacksAndMessages(null)
        hiloTrabajo.quitSafely()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun iniciarPrimerPlano(subtitulo: String) {
        val notif = construirNotificacion(subtitulo)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(ID_NOTIFICACION, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(ID_NOTIFICACION, notif)
        }
    }

    private fun registrarObservadores() {
        limpiarObservadores()
        val carpetas = BaseDatosSync.obtener(this).listarCarpetasCalientes()

        val dispararDebounce: () -> Unit = {
            manejador.removeCallbacks(tareaDebouncedSync)
            manejador.postDelayed(tareaDebouncedSync, DEBOUNCE_CAMBIOS_MS)
        }

        // 1. Observadores sobre cada carpeta configurada (path: directo o SAF content://)
        for (carpeta in carpetas) {
            try {
                if (!ExploradorSaf.esRutaLocalDirecta(carpeta.uriArbol)) {
                    val treeUri = Uri.parse(carpeta.uriArbol)
                    val treeId = DocumentsContract.getTreeDocumentId(treeUri)
                    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeId)
                    val obs = object : ContentObserver(manejador) {
                        override fun onChange(selfChange: Boolean) {
                            dispararDebounce()
                        }
                    }
                    contentResolver.registerContentObserver(childrenUri, true, obs)
                    observadoresContenido.add(obs)
                }

                // 2. FileObserver directo sobre almacenamiento primario legible
                val dirLocal = ExploradorSaf.resolverDirectorioLocalSiExiste(carpeta.uriArbol)
                if (dirLocal != null) {
                    val fileObs = crearFileObserver(dirLocal.absolutePath, dispararDebounce)
                    fileObs.startWatching()
                    observadoresArchivo.add(fileObs)
                }
            } catch (_: Exception) {
            }
        }

        // 3. Observador de MediaStore como disparador adicional para fotos/descargas nuevas
        try {
            val mediaObs = object : ContentObserver(manejador) {
                override fun onChange(selfChange: Boolean) {
                    dispararDebounce()
                }
            }
            contentResolver.registerContentObserver(
                MediaStore.Files.getContentUri("external"),
                true,
                mediaObs
            )
            observadoresContenido.add(mediaObs)
        } catch (_: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    private fun crearFileObserver(ruta: String, onEvento: () -> Unit): FileObserver {
        val mascara = FileObserver.CLOSE_WRITE or
            FileObserver.MOVED_TO or
            FileObserver.CREATE or
            FileObserver.MODIFY
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            object : FileObserver(java.io.File(ruta), mascara) {
                override fun onEvent(event: Int, path: String?) {
                    if (path != null && !path.startsWith(".")) onEvento()
                }
            }
        } else {
            object : FileObserver(ruta, mascara) {
                override fun onEvent(event: Int, path: String?) {
                    if (path != null && !path.startsWith(".")) onEvento()
                }
            }
        }
    }

    private fun limpiarObservadores() {
        for (obs in observadoresContenido) {
            try {
                contentResolver.unregisterContentObserver(obs)
            } catch (_: Exception) {
            }
        }
        observadoresContenido.clear()

        for (fObs in observadoresArchivo) {
            try {
                fObs.stopWatching()
            } catch (_: Exception) {
            }
        }
        observadoresArchivo.clear()
    }

    private fun ejecutarBarridoCaliente() {
        val resultado = MotorSincronizacion.sincronizarCarpetasCalientes(this)
        if (resultado.totalCambios > 0) {
            actualizarNotificacion("Última subida en caliente: +${resultado.totalCambios} archivo(s)")
        } else {
            actualizarNotificacion(construirTextoEstado())
        }
    }

    private fun construirTextoEstado(): String {
        val db = BaseDatosSync.obtener(this)
        val n = db.listarCarpetasCalientes().size
        val peers = db.listarDispositivosConfianzaActivos().size
        val sufijoReceptor = if (ServidorSyncLan.estaActivo()) " · Receptor Wi-Fi" else ""
        return if (n == 0) {
            "Red local ($peers vinculados)$sufijoReceptor"
        } else {
            "Vigilando $n carpeta(s) → $peers disp.$sufijoReceptor"
        }
    }

    private fun crearCanalNotificacion() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val canal = NotificationChannel(
                CANAL_ID,
                "Sincronización en segundo plano",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Notificación discreta del servicio de detección en caliente."
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(canal)
        }
    }

    private fun actualizarNotificacion(texto: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.notify(ID_NOTIFICACION, construirNotificacion(texto))
    }

    private fun construirNotificacion(texto: String): Notification {
        val flagsPi = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        val intentAbrir = Intent(this, ActividadDesbloqueo::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val piAbrir = PendingIntent.getActivity(this, 10, intentAbrir, flagsPi)

        val intentSync = Intent(this, ServicioMonitor::class.java).setAction(ACCION_SINCRONIZAR_AHORA)
        val piSync = PendingIntent.getService(this, 11, intentSync, flagsPi)

        val intentDetener = Intent(this, ServicioMonitor::class.java).setAction(ACCION_DETENER)
        val piDetener = PendingIntent.getService(this, 12, intentDetener, flagsPi)

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CANAL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        return builder
            .setSmallIcon(R.drawable.ic_nube_discreta)
            .setContentTitle("Servicio de respaldo activo")
            .setContentText(texto)
            .setOngoing(true)
            .setContentIntent(piAbrir)
            .addAction(
                Notification.Action.Builder(null as Icon?, "Sincronizar", piSync).build()
            )
            .addAction(
                Notification.Action.Builder(null as Icon?, "Detener", piDetener).build()
            )
            .build()
    }

    companion object {
        private const val CANAL_ID = "synchide_monitor"
        private const val ID_NOTIFICACION = 2041
        private const val DEBOUNCE_CAMBIOS_MS = 4_000L
        private const val INTERVALO_RESPALDO_MS = 30_000L

        const val ACCION_INICIAR = "com.ea.synchide.MONITOR_INICIAR"
        const val ACCION_RECARGAR = "com.ea.synchide.MONITOR_RECARGAR"
        const val ACCION_DETENER = "com.ea.synchide.MONITOR_DETENER"
        const val ACCION_SINCRONIZAR_AHORA = "com.ea.synchide.MONITOR_SYNC_AHORA"

        fun iniciarORecargar(context: Context) {
            val intent = Intent(context, ServicioMonitor::class.java).setAction(ACCION_RECARGAR)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun detener(context: Context) {
            val intent = Intent(context, ServicioMonitor::class.java).setAction(ACCION_DETENER)
            context.stopService(intent)
        }
    }
}
