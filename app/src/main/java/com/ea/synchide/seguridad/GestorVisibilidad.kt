package com.ea.synchide.seguridad

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.ea.synchide.datos.BaseDatosSync
import com.ea.synchide.datos.EstiloWidget
import com.ea.synchide.datos.PreferenciasSeguras
import com.ea.synchide.datos.RolLocal
import com.ea.synchide.widget.WidgetAcceso
import com.ea.synchide.widget.WidgetServidorHosts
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

    /**
     * Habilita únicamente los proveedores de widget correspondientes al rol activo:
     * - Modo Cliente: WidgetAcceso y WidgetStealth habilitados; WidgetServidorHosts deshabilitado.
     * - Modo Servidor: WidgetServidorHosts habilitado; WidgetAcceso y WidgetStealth deshabilitados.
     */
    fun sincronizarWidgetsSegunRol(context: Context, rol: RolLocal) {
        if (rol == RolLocal.NO_DEFINIDO) return
        val esServidor = rol == RolLocal.SERVIDOR
        establecerComponenteHabilitado(context, WidgetAcceso::class.java, !esServidor)
        establecerComponenteHabilitado(context, WidgetStealth::class.java, !esServidor)
        establecerComponenteHabilitado(context, WidgetServidorHosts::class.java, esServidor)
    }

    private fun establecerComponenteHabilitado(
        context: Context,
        clase: Class<*>,
        habilitado: Boolean
    ) {
        try {
            val pm = context.packageManager
            val componente = ComponentName(context, clase)
            val estadoDeseado = if (habilitado) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            if (pm.getComponentEnabledSetting(componente) != estadoDeseado) {
                pm.setComponentEnabledSetting(
                    componente,
                    estadoDeseado,
                    PackageManager.DONT_KILL_APP
                )
            }
        } catch (_: Exception) {
        }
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

    fun cantidadWidgetsServidorColocados(context: Context): Int {
        return try {
            val manager = AppWidgetManager.getInstance(context)
            manager.getAppWidgetIds(ComponentName(context, WidgetServidorHosts::class.java)).size
        } catch (_: Exception) {
            0
        }
    }

    /**
     * Solicita al launcher fijar el widget de acceso (Android 8.0+, exclusivo Modo Cliente).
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
            val intentExito = Intent(context, claseProveedor).apply {
                action = WidgetAcceso.ACCION_FORZAR_ACTUALIZACION
            }
            val callback = PendingIntent.getBroadcast(
                context,
                if (estilo == EstiloWidget.STEALTH) 4102 else 4101,
                intentExito,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            manager.requestPinAppWidget(proveedor, null, callback)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Solicita al launcher fijar el widget de hosts en línea (Android 8.0+, exclusivo Modo Servidor).
     */
    fun solicitarFijarWidgetServidor(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return try {
            val manager = AppWidgetManager.getInstance(context)
            if (!manager.isRequestPinAppWidgetSupported) return false
            val proveedor = ComponentName(context, WidgetServidorHosts::class.java)
            val intentExito = Intent(context, WidgetServidorHosts::class.java).apply {
                action = WidgetServidorHosts.ACCION_REFRESCAR_HOSTS
            }
            val callback = PendingIntent.getBroadcast(
                context,
                4103,
                intentExito,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            manager.requestPinAppWidget(proveedor, null, callback)
        } catch (_: Exception) {
            false
        }
    }
}
