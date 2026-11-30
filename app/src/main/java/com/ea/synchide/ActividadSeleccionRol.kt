package com.ea.synchide

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import com.ea.synchide.datos.BaseDatosSync
import com.ea.synchide.datos.PreferenciasSeguras
import com.ea.synchide.datos.RolLocal
import com.ea.synchide.datos.SesionBloqueo
import com.ea.synchide.red.GestorVinculacion
import com.ea.synchide.seguridad.GestorVisibilidad
import com.ea.synchide.widget.WidgetAcceso

/**
 * Pantalla de selección inicial de rol (Cliente o Servidor).
 * Se muestra la primera vez que se abre SyncHide o cuando el usuario solicita cambiar de rol.
 */
class ActividadSeleccionRol : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = PreferenciasSeguras(this)
        if (prefs.rolLocal != RolLocal.SERVIDOR && prefs.bloquearCapturas) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }

        setContentView(R.layout.actividad_seleccion_rol)
        aplicarMargenesSistema()

        findViewById<View>(R.id.cardRolCliente).setOnClickListener { seleccionarRol(RolLocal.CLIENTE) }
        findViewById<Button>(R.id.btnElegirCliente).setOnClickListener { seleccionarRol(RolLocal.CLIENTE) }

        findViewById<View>(R.id.cardRolServidor).setOnClickListener { seleccionarRol(RolLocal.SERVIDOR) }
        findViewById<Button>(R.id.btnElegirServidor).setOnClickListener { seleccionarRol(RolLocal.SERVIDOR) }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        SesionBloqueo.registrarActividad()
    }

    private fun aplicarMargenesSistema() {
        val raiz = findViewById<View>(R.id.raizSeleccionRol)
        val contenido = findViewById<View>(R.id.contenidoSeleccionRol)
        val padTopBase = contenido.paddingTop
        val padBottomBase = contenido.paddingBottom

        raiz.setOnApplyWindowInsetsListener { _, insets ->
            val top: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                top = sys.top
                bottom = sys.bottom
            } else {
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            contenido.setPadding(
                contenido.paddingLeft,
                padTopBase + top,
                contenido.paddingRight,
                padBottomBase + bottom
            )
            insets
        }
        raiz.requestApplyInsets()
    }

    private fun seleccionarRol(rol: RolLocal) {
        val prefs = PreferenciasSeguras(this)
        prefs.rolLocal = rol
        prefs.receptorWifiActivo = true
        if (rol == RolLocal.CLIENTE) {
            GestorVinculacion.cancelarCodigoTemporal()
        } else if (rol == RolLocal.SERVIDOR && GestorVisibilidad.estaIconoOculto(this)) {
            GestorVisibilidad.establecerIconoOculto(this, false)
            BaseDatosSync.obtener(this).registrarEvento(
                "OCULTO",
                "Icono del launcher restaurado (el modo oculto es exclusivo del Modo Cliente)."
            )
        }
        GestorVisibilidad.sincronizarWidgetsSegunRol(this, rol)
        WidgetAcceso.actualizarTodos(this)
        BaseDatosSync.obtener(this).registrarEvento("ROL", "Dispositivo configurado en modo ${rol.etiqueta}.")

        val tabInicial = if (rol == RolLocal.SERVIDOR) {
            ActividadPrincipal.TAB_RED
        } else {
            ActividadPrincipal.TAB_CARPETAS
        }

        val intent = Intent(this, ActividadPrincipal::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(ActividadPrincipal.EXTRA_TAB_INICIAL, tabInicial)
        }
        startActivity(intent)
        finish()
    }
}
