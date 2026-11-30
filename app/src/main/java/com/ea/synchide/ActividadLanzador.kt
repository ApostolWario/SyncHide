package com.ea.synchide

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Actividad de entrada del launcher. Se desactiva cuando el usuario oculta el icono,
 * manteniendo ActividadPrincipal siempre habilitada para abrirse desde el widget con PIN.
 */
class ActividadLanzador : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val destino = Intent(this, ActividadPrincipal::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(destino)
        finish()
    }
}
