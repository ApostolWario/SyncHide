package com.ea.synchide.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.ea.synchide.ActividadPrincipal
import com.ea.synchide.R
import com.ea.synchide.datos.BaseDatosSync
import com.ea.synchide.datos.DispositivoConfianza
import com.ea.synchide.datos.PreferenciasSeguras
import com.ea.synchide.datos.RolLocal
import com.ea.synchide.datos.RolRemoto
import com.ea.synchide.red.ActividadExploradorRemoto
import com.ea.synchide.red.ClienteSyncLan
import com.ea.synchide.red.GestorVinculacion
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Widget exclusivo del Modo Servidor que muestra los hosts Clientes vinculados
 * con su estado en línea (esfera verde/roja), botón de refresco en vivo y acceso directo
 * al explorador remoto de cada Cliente.
 */
class WidgetServidorHosts : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACCION_REFRESCAR_HOSTS) {
            val appCtx = context.applicationContext
            val pendingResult = goAsync()
            ejecutorRefresco.execute {
                try {
                    actualizarInstancias(appCtx, sondeando = true)
                    sondearClientesDesdeWidget(appCtx)
                    actualizarInstancias(appCtx, sondeando = false)
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val appCtx = context.applicationContext
        for (appWidgetId in appWidgetIds) {
            actualizarInstancia(appCtx, appWidgetManager, appWidgetId, sondeando = false)
        }
        val pendingResult = goAsync()
        ejecutorRefresco.execute {
            try {
                sondearClientesDesdeWidget(appCtx)
                actualizarInstancias(appCtx, sondeando = false)
            } finally {
                pendingResult.finish()
            }
        }
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        actualizarInstancias(context.applicationContext, sondeando = false)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        actualizarInstancia(context.applicationContext, appWidgetManager, appWidgetId, sondeando = false)
    }

    companion object {
        const val ACCION_REFRESCAR_HOSTS = "com.ea.synchide.widget.ACCION_REFRESCAR_HOSTS"

        private val ejecutorRefresco = Executors.newSingleThreadExecutor()
        private val ejecutorSondeo = Executors.newFixedThreadPool(4)

        private data class FilaHostIds(
            val contenedor: Int,
            val esfera: Int,
            val nombre: Int,
            val estado: Int
        )

        private val FILAS_HOST = listOf(
            FilaHostIds(R.id.filaWidgetHost1, R.id.imgWidgetHostEsfera1, R.id.txtWidgetHostNombre1, R.id.txtWidgetHostEstado1),
            FilaHostIds(R.id.filaWidgetHost2, R.id.imgWidgetHostEsfera2, R.id.txtWidgetHostNombre2, R.id.txtWidgetHostEstado2),
            FilaHostIds(R.id.filaWidgetHost3, R.id.imgWidgetHostEsfera3, R.id.txtWidgetHostNombre3, R.id.txtWidgetHostEstado3),
            FilaHostIds(R.id.filaWidgetHost4, R.id.imgWidgetHostEsfera4, R.id.txtWidgetHostNombre4, R.id.txtWidgetHostEstado4),
            FilaHostIds(R.id.filaWidgetHost5, R.id.imgWidgetHostEsfera5, R.id.txtWidgetHostNombre5, R.id.txtWidgetHostEstado5)
        )

        fun actualizarInstancias(context: Context, sondeando: Boolean = false) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, WidgetServidorHosts::class.java))
            if (ids.isEmpty()) return
            for (id in ids) {
                actualizarInstancia(context, manager, id, sondeando)
            }
        }

        private fun sondearClientesDesdeWidget(context: Context) {
            val prefs = PreferenciasSeguras(context)
            if (prefs.rolLocal != RolLocal.SERVIDOR) return
            val clientes = BaseDatosSync.obtener(context)
                .listarDispositivosConfianza()
                .filter { it.rolRemoto == RolRemoto.CLIENTE }
            if (clientes.isEmpty()) return

            val latch = CountDownLatch(clientes.size)
            for (peer in clientes) {
                ejecutorSondeo.execute {
                    try {
                        ClienteSyncLan.comprobarEnLineaRapido(context, peer, 1_500)
                    } finally {
                        latch.countDown()
                    }
                }
            }
            try {
                latch.await(3_000L, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        private fun actualizarInstancia(
            context: Context,
            manager: AppWidgetManager,
            appWidgetId: Int,
            sondeando: Boolean
        ) {
            val prefs = PreferenciasSeguras(context)
            val vistas = RemoteViews(context.packageName, R.layout.widget_servidor_hosts)
            val hora = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

            val intentPrincipal = Intent(context, ActividadPrincipal::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(ActividadPrincipal.EXTRA_TAB_INICIAL, ActividadPrincipal.TAB_RED)
            }
            val piPrincipal = PendingIntent.getActivity(
                context,
                appWidgetId + 2500,
                intentPrincipal,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            vistas.setOnClickPendingIntent(R.id.widgetServidorCabecera, piPrincipal)
            vistas.setOnClickPendingIntent(R.id.txtWidgetServidorVacio, piPrincipal)
            vistas.setOnClickPendingIntent(R.id.txtWidgetServidorMas, piPrincipal)

            val intentRefresco = Intent(context, WidgetServidorHosts::class.java).apply {
                action = ACCION_REFRESCAR_HOSTS
            }
            val piRefresco = PendingIntent.getBroadcast(
                context,
                appWidgetId + 2600,
                intentRefresco,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            vistas.setOnClickPendingIntent(R.id.btnWidgetServidorRefrescar, piRefresco)

            if (prefs.rolLocal != RolLocal.SERVIDOR) {
                vistas.setTextViewText(R.id.txtWidgetServidorResumen, "Solo disponible en Modo Servidor")
                vistas.setTextViewText(
                    R.id.txtWidgetServidorVacio,
                    "Cambia el dispositivo a Modo Servidor para supervisar tus hosts en línea."
                )
                vistas.setViewVisibility(R.id.txtWidgetServidorVacio, View.VISIBLE)
                vistas.setViewVisibility(R.id.txtWidgetServidorMas, View.GONE)
                for (fila in FILAS_HOST) {
                    vistas.setViewVisibility(fila.contenedor, View.GONE)
                }
                manager.updateAppWidget(appWidgetId, vistas)
                return
            }

            val clientes = BaseDatosSync.obtener(context)
                .listarDispositivosConfianza()
                .filter { it.rolRemoto == RolRemoto.CLIENTE }

            val ordenados: List<Pair<DispositivoConfianza, Boolean>> = clientes
                .map { peer -> peer to GestorVinculacion.estaConectado(peer.idDispositivo) }
                .sortedWith(compareByDescending<Pair<DispositivoConfianza, Boolean>> { it.second }.thenBy { it.first.nombre.lowercase() })

            val enLinea = ordenados.count { it.second }
            val resumen = when {
                sondeando -> "Comprobando hosts…"
                ordenados.isEmpty() -> "Sin clientes vinculados · $hora"
                else -> "$enLinea / ${ordenados.size} en línea · $hora"
            }
            vistas.setTextViewText(R.id.txtWidgetServidorResumen, resumen)

            if (ordenados.isEmpty()) {
                vistas.setTextViewText(
                    R.id.txtWidgetServidorVacio,
                    "Sin clientes vinculados. Toca aquí para abrir SyncHide."
                )
                vistas.setViewVisibility(R.id.txtWidgetServidorVacio, View.VISIBLE)
                vistas.setViewVisibility(R.id.txtWidgetServidorMas, View.GONE)
                for (fila in FILAS_HOST) {
                    vistas.setViewVisibility(fila.contenedor, View.GONE)
                }
            } else {
                vistas.setViewVisibility(R.id.txtWidgetServidorVacio, View.GONE)
                val colorConectado = context.getColor(R.color.verde_ok)
                val colorDesconectado = context.getColor(R.color.tinta_suave)

                for (i in FILAS_HOST.indices) {
                    val fila = FILAS_HOST[i]
                    if (i < ordenados.size) {
                        val (peer, conectado) = ordenados[i]
                        vistas.setViewVisibility(fila.contenedor, View.VISIBLE)
                        vistas.setImageViewResource(
                            fila.esfera,
                            if (conectado) R.drawable.esfera_conectado else R.drawable.esfera_desconectado
                        )
                        vistas.setTextViewText(fila.nombre, peer.nombre)
                        val textoEstado = if (conectado) {
                            if (peer.ultimaIp.isNotBlank()) "En línea · ${peer.ultimaIp}" else "En línea"
                        } else {
                            "Desconectado"
                        }
                        vistas.setTextViewText(fila.estado, textoEstado)
                        vistas.setTextColor(fila.estado, if (conectado) colorConectado else colorDesconectado)

                        val intentHost = Intent(context, ActividadExploradorRemoto::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            putExtra(ActividadExploradorRemoto.EXTRA_ID_CLIENTE, peer.idDispositivo)
                        }
                        val piHost = PendingIntent.getActivity(
                            context,
                            appWidgetId * 10 + i + 3000,
                            intentHost,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                        vistas.setOnClickPendingIntent(fila.contenedor, piHost)
                    } else {
                        vistas.setViewVisibility(fila.contenedor, View.GONE)
                    }
                }

                val restantes = ordenados.size - FILAS_HOST.size
                if (restantes > 0) {
                    vistas.setTextViewText(R.id.txtWidgetServidorMas, "+$restantes host(s) más en SyncHide")
                    vistas.setViewVisibility(R.id.txtWidgetServidorMas, View.VISIBLE)
                } else {
                    vistas.setViewVisibility(R.id.txtWidgetServidorMas, View.GONE)
                }
            }

            manager.updateAppWidget(appWidgetId, vistas)
        }
    }
}
