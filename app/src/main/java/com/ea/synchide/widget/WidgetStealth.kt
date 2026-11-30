package com.ea.synchide.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.widget.RemoteViews
import com.ea.synchide.R

/**
 * Widget «Stealth» 1×1 totalmente traslúcido para Modo Cliente.
 * Permite abrir SyncHide mediante PIN tocando una celda invisible de la pantalla de inicio.
 */
class WidgetStealth : AppWidgetProvider() {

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
        actualizarInstancias(context)
    }

    companion object {
        fun actualizarInstancias(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, WidgetStealth::class.java))
            for (id in ids) {
                actualizarInstancia(context, manager, id)
            }
        }

        private fun actualizarInstancia(
            context: Context,
            manager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val vistas = RemoteViews(context.packageName, R.layout.widget_stealth)
            val pi = WidgetAcceso.construirPendingIntentDesbloqueo(context, appWidgetId + 1500)
            vistas.setOnClickPendingIntent(R.id.widgetContenedor, pi)
            manager.updateAppWidget(appWidgetId, vistas)
        }
    }
}
