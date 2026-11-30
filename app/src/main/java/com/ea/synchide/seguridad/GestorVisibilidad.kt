package com.ea.synchide.seguridad

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.ea.synchide.datos.BaseDatosSync
import com.ea.synchide.datos.EstiloWidget
import com.ea.synchide.datos.PreferenciasSeguras
import com.ea.synchide.widget.WidgetAcceso
import com.ea.synchide.widget.WidgetStealth

/**
 * Controla la visibilidad del icono de la aplicación en el launcher activando/desactivando
 * ActividadLanzador (mientras ActividadPrincipal queda siempre accesible desde el widget + PIN).
 */
object GestorVisibilidad {

    private const val NOMBRE_COMPONENTE_LAUNCHER = ".ActividadLanzador"

    private fun componenteLauncher(context: Context): ComponentName {
        return ComponentName(context.packageName, context.packageName + NOMBRE_COMPONENTE_LAUNCHER)
    }

    fun estaIconoOculto(context: Context): Boolean {
        val estado = context.packageManager.getComponentEnabledSetting(componenteLauncher(context))
        return estado == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }

    fun establecerIconoOculto(context: Context, ocultar: Boolean) {
        val nuevoEstado = if (ocultar) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        context.packageManager.setComponentEnabledSetting(
            componenteLauncher(context),
            nuevoEstado,
            PackageManager.DONT_KILL_APP
        )
        BaseDatosSync.obtener(context).registrarEvento(
            "SEGURIDAD",
            if (ocultar) "Icono ocultado en el launcher." else "Icono restaurado en el launcher."
        )
    }

    fun cantidadWidgetsColocados(context: Context): Int {
        return try {
            val manager = AppWidgetManager.getInstance(context)
            val idsAcceso = manager.getAppWidgetIds(ComponentName(context, WidgetAcceso::class.java))
            val idsStealth = manager.getAppWidgetIds(ComponentName(context, WidgetStealth::class.java))
            idsAcceso.size + idsStealth.size
        } catch (_: Exception) {
            0
        }
    }

    /**
     * Solicita al launcher fijar el widget de acceso (Android 8.0+).
     * Si el estilo activo es Stealth, fija el proveedor nativo 1×1 traslúcido (WidgetStealth).
     * Devuelve true si el launcher aceptó mostrar el diálogo de fijación.
     */
    fun solicitarFijarWidget(
        context: Context,
        estilo: EstiloWidget = PreferenciasSeguras(context).estiloWidget
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return try {
            val manager = AppWidgetManager.getInstance(context)
            if (!manager.isRequestPinAppWidgetSupported) return false
            val claseProveedor = if (estilo == EstiloWidget.STEALTH) {
                WidgetStealth::class.java
            } else {
                WidgetAcceso::class.java
            }
            val proveedor = ComponentName(context, claseProveedor)
            manager.requestPinAppWidget(proveedor, null, null)
        } catch (_: Exception) {
            false
        }
    }
}
