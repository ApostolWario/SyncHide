package com.ea.synchide.datos

/**
 * Carpeta local seleccionada mediante Storage Access Framework (SAF)
 * para sincronizar con dispositivos SyncHide de confianza en la red Wi-Fi.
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
 * Dispositivo SyncHide descubierto en la red local Wi-Fi (aún no vinculado o ya conocido).
 */
data class DispositivoDescubierto(
    val idDispositivo: String,
    val nombre: String,
    val ip: String,
    val puerto: Int,
    val vistoEnMs: Long = System.currentTimeMillis()
)

/**
 * Dispositivo SyncHide con relación de confianza establecida mediante vinculación.
 * La clave compartida se almacena cifrada con Android Keystore.
 */
data class DispositivoConfianza(
    val id: Long = 0L,
    val idDispositivo: String,
    val nombre: String,
    val ultimaIp: String,
    val puerto: Int,
    val claveCompartidaBase64: String,
    val activo: Boolean = true,
    val fechaVinculacion: Long = System.currentTimeMillis(),
    val ultimaConexion: Long = 0L
)

/**
 * Estado persistido de cada archivo sincronizado hacia un dispositivo de confianza concreto.
 */
data class RegistroArchivo(
    val id: Long = 0L,
    val carpetaId: Long,
    val idDispositivoDestino: String,
    val uriDocumento: String,
    val rutaRelativa: String,
    val nombre: String,
    val tamano: Long,
    val ultimaModificacion: Long,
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
 * Resumen de una ejecución de sincronización en red local.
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
