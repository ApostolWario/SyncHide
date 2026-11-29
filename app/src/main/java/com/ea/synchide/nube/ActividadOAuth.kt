package com.ea.synchide.nube

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.ea.synchide.ActividadPrincipal
import com.ea.synchide.datos.BaseDatosSync
import com.ea.synchide.datos.SesionBloqueo
import com.ea.synchide.sincronizacion.MotorSincronizacion
import java.util.concurrent.Executors

/**
 * Recibe la redirección OAuth 2.0 (com.ea.synchide:/oauth2redirect) tras iniciar sesión
 * con Google en el navegador y completa el intercambio PKCE del código de autorización.
 */
class ActividadOAuth : Activity() {

    private val ejecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = intent?.data
        if (data == null) {
            volverAPrincipal("No se recibieron datos de autenticación.")
            return
        }

        ejecutor.execute {
            val mensaje = try {
                val perfil = OAuthGoogle(applicationContext).completarAutorizacion(data)
                BaseDatosSync.obtener(applicationContext).registrarEvento(
                    "GOOGLE",
                    "Cuenta conectada: ${perfil.correo.ifEmpty { "Google Drive" }}"
                )
                MotorSincronizacion.notificarCambiosUi(applicationContext)
                "Cuenta conectada: ${perfil.correo.ifEmpty { "Google Drive" }}"
            } catch (e: Exception) {
                val err = e.message ?: "Error completando acceso con Google."
                BaseDatosSync.obtener(applicationContext).registrarEvento("ERROR", err)
                err
            }

            runOnUiThread {
                volverAPrincipal(mensaje)
            }
        }
    }

    private fun volverAPrincipal(mensaje: String) {
        SesionBloqueo.finalizarFlujoExterno()
        Toast.makeText(applicationContext, mensaje, Toast.LENGTH_LONG).show()
        val intent = Intent(this, ActividadPrincipal::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(ActividadPrincipal.EXTRA_TAB_INICIAL, ActividadPrincipal.TAB_NUBE)
        }
        startActivity(intent)
        finish()
    }

    override fun onDestroy() {
        ejecutor.shutdown()
        super.onDestroy()
    }
}
