package com.ea.synchide.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.ea.synchide.R
import com.ea.synchide.datos.BaseDatosSync
import com.ea.synchide.datos.EstiloWidget
import com.ea.synchide.datos.PreferenciasSeguras
import com.ea.synchide.seguridad.ActividadDesbloqueo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Widget discreto para la pantalla de inicio que permite invocar la app oculta
 * solicitando el PIN configurado antes de acceder.
 */
class WidgetAcceso : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            actualizarInstancia(context, appWidgetManager, appWidgetId)
        }
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        actualizarTodos(context)
    }

    companion object {
        fun actualizarTodos(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, WidgetAcceso::class.java))
            for (id in ids) {
                actualizarInstancia(context, manager, id)
            }
        }

        private fun actualizarInstancia(
            context: Context,
            manager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val prefs = PreferenciasSeguras(context)
            val estilo = prefs.estiloWidget

            val layoutId = when (estilo) {
                EstiloWidget.DISCRETO_NOTAS -> R.layout.widget_discreto_notas
                EstiloWidget.MINIMALISTA -> R.layout.widget_minimalista
                EstiloWidget.ESTADO_SYNC -> R.layout.widget_estado_sync
            }
            val vistas = RemoteViews(context.packageName, layoutId)

            val formatoFecha = SimpleDateFormat("EEE, dd MMM", Locale.getDefault())
            val formatoHora = SimpleDateFormat("HH:mm", Locale.getDefault())
            val ahora = Date()

            when (estilo) {
                EstiloWidget.DISCRETO_NOTAS -> {
                    vistas.setTextViewText(R.id.widgetTitulo, prefs.tituloDiscretoWidget.ifBlank { "Notas rápidas" })
                    vistas.setTextViewText(
                        R.id.widgetSubtitulo,
                        "${formatoFecha.format(ahora)} · Toca para abrir"
                    )
                }
                EstiloWidget.MINIMALISTA -> {
                    vistas.setTextViewText(R.id.widgetTitulo, formatoHora.format(ahora))
                    vistas.setTextViewText(R.id.widgetSubtitulo, formatoFecha.format(ahora))
                }
                EstiloWidget.ESTADO_SYNC -> {
                    val activas = BaseDatosSync.obtener(context).listarCarpetasActivas().size
                    val subtitulo = if (prefs.ultimaSyncGlobal > 0L) {
                        val horaSync = formatoHora.format(Date(prefs.ultimaSyncGlobal))
                        "$activas carpeta(s) · $horaSync"
                    } else {
                        "$activas carpeta(s) configuradas"
                    }
                    vistas.setTextViewText(R.id.widgetTitulo, "Respaldo")
                    vistas.setTextViewText(R.id.widgetSubtitulo, subtitulo)
                }
            }

            val intentDesbloqueo = Intent(context, ActividadDesbloqueo::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(ActividadDesbloqueo.EXTRA_FORZAR_PIN, true)
            }
            val pi = PendingIntent.getActivity(
                context,
                appWidgetId + 500,
                intentDesbloqueo,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            vistas.setOnClickPendingIntent(R.id.widgetContenedor, pi)
            manager.updateAppWidget(appWidgetId, vistas)
        }
    }
}
