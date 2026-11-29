package com.ea.synchide.datos

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Base de datos SQLite local para carpetas configuradas, índice de archivos sincronizados
 * y registro histórico de eventos.
 */
class BaseDatosSync(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    NOMBRE_BD,
    null,
    VERSION_BD
) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE carpetas (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                uri_arbol TEXT NOT NULL UNIQUE,
                nombre_mostrar TEXT NOT NULL,
                carpeta_remota TEXT NOT NULL,
                incluir_subcarpetas INTEGER NOT NULL DEFAULT 1,
                modo_caliente INTEGER NOT NULL DEFAULT 1,
                activa INTEGER NOT NULL DEFAULT 1,
                ultima_sincronizacion INTEGER NOT NULL DEFAULT 0,
                archivos_subidos INTEGER NOT NULL DEFAULT 0,
                estado_ultimo TEXT NOT NULL DEFAULT 'Sin sincronizar'
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE archivos_sincronizados (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                carpeta_id INTEGER NOT NULL,
                uri_documento TEXT NOT NULL,
                ruta_relativa TEXT NOT NULL,
                nombre TEXT NOT NULL,
                tamano INTEGER NOT NULL DEFAULT 0,
                ultima_modificacion INTEGER NOT NULL DEFAULT 0,
                id_remoto_drive TEXT NOT NULL,
                fecha_subida INTEGER NOT NULL DEFAULT 0,
                estado TEXT NOT NULL DEFAULT 'OK',
                UNIQUE(carpeta_id, ruta_relativa),
                FOREIGN KEY(carpeta_id) REFERENCES carpetas(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE historial_eventos (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp INTEGER NOT NULL,
                tipo TEXT NOT NULL,
                mensaje TEXT NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL("CREATE INDEX idx_archivos_carpeta ON archivos_sincronizados(carpeta_id)")
        db.execSQL("CREATE INDEX idx_eventos_fecha ON historial_eventos(timestamp DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Migraciones futuras aquí
    }

    // --- Carpetas ---

    fun insertarOActualizarCarpeta(carpeta: CarpetaSincronizacion): Long {
        val db = writableDatabase
        val existente = obtenerCarpetaPorUri(carpeta.uriArbol)
        val cv = ContentValues().apply {
            put("uri_arbol", carpeta.uriArbol)
            put("nombre_mostrar", carpeta.nombreMostrar)
            put("carpeta_remota", carpeta.carpetaRemota)
            put("incluir_subcarpetas", if (carpeta.incluirSubcarpetas) 1 else 0)
            put("modo_caliente", if (carpeta.modoCaliente) 1 else 0)
            put("activa", if (carpeta.activa) 1 else 0)
            put("ultima_sincronizacion", carpeta.ultimaSincronizacion)
            put("archivos_subidos", carpeta.archivosSubidos)
            put("estado_ultimo", carpeta.estadoUltimo)
        }
        return if (existente != null) {
            db.update("carpetas", cv, "id = ?", arrayOf(existente.id.toString()))
            existente.id
        } else {
            db.insert("carpetas", null, cv)
        }
    }

    fun obtenerCarpetaPorUri(uriArbol: String): CarpetaSincronizacion? {
        readableDatabase.query(
            "carpetas",
            null,
            "uri_arbol = ?",
            arrayOf(uriArbol),
            null,
            null,
            null
        ).use { cursor ->
            if (cursor.moveToFirst()) return leerCarpeta(cursor)
        }
        return null
    }

    fun obtenerCarpetaPorId(id: Long): CarpetaSincronizacion? {
        readableDatabase.query(
            "carpetas",
            null,
            "id = ?",
            arrayOf(id.toString()),
            null,
            null,
            null
        ).use { cursor ->
            if (cursor.moveToFirst()) return leerCarpeta(cursor)
        }
        return null
    }

    fun listarCarpetas(): List<CarpetaSincronizacion> {
        val lista = mutableListOf<CarpetaSincronizacion>()
        readableDatabase.query(
            "carpetas",
            null,
            null,
            null,
            null,
            null,
            "id DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                lista.add(leerCarpeta(cursor))
            }
        }
        return lista
    }

    fun listarCarpetasActivas(): List<CarpetaSincronizacion> {
        return listarCarpetas().filter { it.activa }
    }

    fun listarCarpetasCalientes(): List<CarpetaSincronizacion> {
        return listarCarpetas().filter { it.activa && it.modoCaliente }
    }

    fun actualizarOpcionesCarpeta(
        id: Long,
        activa: Boolean,
        modoCaliente: Boolean,
        incluirSubcarpetas: Boolean,
        carpetaRemota: String
    ) {
        val cv = ContentValues().apply {
            put("activa", if (activa) 1 else 0)
            put("modo_caliente", if (modoCaliente) 1 else 0)
            put("incluir_subcarpetas", if (incluirSubcarpetas) 1 else 0)
            put("carpeta_remota", carpetaRemota)
        }
        writableDatabase.update("carpetas", cv, "id = ?", arrayOf(id.toString()))
    }

    fun actualizarResultadoCarpeta(
        id: Long,
        ultimaSync: Long,
        archivosSubidos: Int,
        estadoUltimo: String
    ) {
        val cv = ContentValues().apply {
            put("ultima_sincronizacion", ultimaSync)
            put("archivos_subidos", archivosSubidos)
            put("estado_ultimo", estadoUltimo)
        }
        writableDatabase.update("carpetas", cv, "id = ?", arrayOf(id.toString()))
    }

    fun eliminarCarpeta(id: Long) {
        writableDatabase.delete("carpetas", "id = ?", arrayOf(id.toString()))
    }

    // --- Índice de archivos sincronizados ---

    fun obtenerMapaArchivosPorCarpeta(carpetaId: Long): Map<String, RegistroArchivo> {
        val mapa = HashMap<String, RegistroArchivo>()
        readableDatabase.query(
            "archivos_sincronizados",
            null,
            "carpeta_id = ?",
            arrayOf(carpetaId.toString()),
            null,
            null,
            null
        ).use { c ->
            while (c.moveToNext()) {
                val reg = RegistroArchivo(
                    id = c.getLong(c.getColumnIndexOrThrow("id")),
                    carpetaId = c.getLong(c.getColumnIndexOrThrow("carpeta_id")),
                    uriDocumento = c.getString(c.getColumnIndexOrThrow("uri_documento")),
                    rutaRelativa = c.getString(c.getColumnIndexOrThrow("ruta_relativa")),
                    nombre = c.getString(c.getColumnIndexOrThrow("nombre")),
                    tamano = c.getLong(c.getColumnIndexOrThrow("tamano")),
                    ultimaModificacion = c.getLong(c.getColumnIndexOrThrow("ultima_modificacion")),
                    idRemotoDrive = c.getString(c.getColumnIndexOrThrow("id_remoto_drive")),
                    fechaSubida = c.getLong(c.getColumnIndexOrThrow("fecha_subida")),
                    estado = c.getString(c.getColumnIndexOrThrow("estado"))
                )
                mapa[reg.rutaRelativa] = reg
            }
        }
        return mapa
    }

    fun guardarRegistroArchivo(registro: RegistroArchivo) {
        val cv = ContentValues().apply {
            put("carpeta_id", registro.carpetaId)
            put("uri_documento", registro.uriDocumento)
            put("ruta_relativa", registro.rutaRelativa)
            put("nombre", registro.nombre)
            put("tamano", registro.tamano)
            put("ultima_modificacion", registro.ultimaModificacion)
            put("id_remoto_drive", registro.idRemotoDrive)
            put("fecha_subida", registro.fechaSubida)
            put("estado", registro.estado)
        }
        writableDatabase.insertWithOnConflict(
            "archivos_sincronizados",
            null,
            cv,
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun contarArchivosCarpeta(carpetaId: Long): Int {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM archivos_sincronizados WHERE carpeta_id = ?",
            arrayOf(carpetaId.toString())
        ).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    // --- Historial de eventos ---

    fun registrarEvento(tipo: String, mensaje: String) {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("timestamp", System.currentTimeMillis())
            put("tipo", tipo)
            put("mensaje", mensaje)
        }
        db.insert("historial_eventos", null, cv)
        // Mantener como máximo los últimos 150 eventos
        db.execSQL(
            """
            DELETE FROM historial_eventos WHERE id NOT IN (
                SELECT id FROM historial_eventos ORDER BY timestamp DESC LIMIT 150
            )
            """.trimIndent()
        )
    }

    fun listarEventos(limite: Int = 50): List<RegistroEvento> {
        val lista = mutableListOf<RegistroEvento>()
        readableDatabase.query(
            "historial_eventos",
            null,
            null,
            null,
            null,
            null,
            "timestamp DESC",
            limite.toString()
        ).use { c ->
            while (c.moveToNext()) {
                lista.add(
                    RegistroEvento(
                        id = c.getLong(c.getColumnIndexOrThrow("id")),
                        timestamp = c.getLong(c.getColumnIndexOrThrow("timestamp")),
                        tipo = c.getString(c.getColumnIndexOrThrow("tipo")),
                        mensaje = c.getString(c.getColumnIndexOrThrow("mensaje"))
                    )
                )
            }
        }
        return lista
    }

    fun limpiarEventos() {
        writableDatabase.delete("historial_eventos", null, null)
    }

    private fun leerCarpeta(c: android.database.Cursor): CarpetaSincronizacion {
        return CarpetaSincronizacion(
            id = c.getLong(c.getColumnIndexOrThrow("id")),
            uriArbol = c.getString(c.getColumnIndexOrThrow("uri_arbol")),
            nombreMostrar = c.getString(c.getColumnIndexOrThrow("nombre_mostrar")),
            carpetaRemota = c.getString(c.getColumnIndexOrThrow("carpeta_remota")),
            incluirSubcarpetas = c.getInt(c.getColumnIndexOrThrow("incluir_subcarpetas")) == 1,
            modoCaliente = c.getInt(c.getColumnIndexOrThrow("modo_caliente")) == 1,
            activa = c.getInt(c.getColumnIndexOrThrow("activa")) == 1,
            ultimaSincronizacion = c.getLong(c.getColumnIndexOrThrow("ultima_sincronizacion")),
            archivosSubidos = c.getInt(c.getColumnIndexOrThrow("archivos_subidos")),
            estadoUltimo = c.getString(c.getColumnIndexOrThrow("estado_ultimo"))
        )
    }

    companion object {
        private const val NOMBRE_BD = "synchide.db"
        private const val VERSION_BD = 1

        @Volatile
        private var instancia: BaseDatosSync? = null

        fun obtener(context: Context): BaseDatosSync {
            return instancia ?: synchronized(this) {
                instancia ?: BaseDatosSync(context.applicationContext).also { instancia = it }
            }
        }
    }
}
