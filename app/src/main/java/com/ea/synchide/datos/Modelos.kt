package com.ea.synchide.datos

/**
 * Carpeta local seleccionada mediante Storage Access Framework (SAF)
 * para sincronizar con una carpeta en Google Drive.
 */
data class CarpetaSincronizacion(
    val id: Long = 0L,
    val uriArbol: String,
    val nombreMostrar: String,
    val carpetaRemota: String,
    val incluirSubcarpetas: Boolean = true,
    val modoCaliente: Boolean = true,
    val activa: Boolean = true,
    val ultimaSincronizacion: Long = 0L,
    val archivosSubidos: Int = 0,
    val estadoUltimo: String = "Sin sincronizar"
)

/**
 * Estado persistido de cada archivo ya respaldado para evitar subidas duplicadas
 * y detectar cambios por tamaño o fecha de modificación.
 */
data class RegistroArchivo(
    val id: Long = 0L,
    val carpetaId: Long,
    val uriDocumento: String,
    val rutaRelativa: String,
    val nombre: String,
    val tamano: Long,
    val ultimaModificacion: Long,
    val idRemotoDrive: String,
    val fechaSubida: Long,
    val estado: String = "OK"
)

/**
 * Evento registrado en el historial visible dentro de la app.
 */
data class RegistroEvento(
    val id: Long = 0L,
    val timestamp: Long,
    val tipo: String,
    val mensaje: String
)

enum class EstiloWidget(val codigo: String, val etiqueta: String) {
    DISCRETO_NOTAS("notas", "Discreto (Notas rápidas)"),
    MINIMALISTA("minimal", "Minimalista (Utilidad)"),
    ESTADO_SYNC("estado", "Estado de respaldo");

    companion object {
        fun desdeCodigo(codigo: String?): EstiloWidget {
            return entries.firstOrNull { it.codigo == codigo } ?: DISCRETO_NOTAS
        }
    }
}

enum class ModoProgramacion(val codigo: String) {
    INTERVALO("intervalo"),
    HORA_DIARIA("diaria");

    companion object {
        fun desdeCodigo(codigo: String?): ModoProgramacion {
            return entries.firstOrNull { it.codigo == codigo } ?: INTERVALO
        }
    }
}

/**
 * Resumen de una ejecución de sincronización.
 */
data class ResultadoSincronizacion(
    val subidos: Int = 0,
    val actualizados: Int = 0,
    val omitidos: Int = 0,
    val errores: Int = 0,
    val mensaje: String = ""
) {
    val totalCambios: Int get() = subidos + actualizados
}

/**
 * Información básica de la cuenta Google conectada.
 */
data class InfoCuentaGoogle(
    val correo: String,
    val nombre: String,
    val usoBytes: Long,
    val limiteBytes: Long
)
