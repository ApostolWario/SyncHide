package com.ea.synchide.sincronizacion

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import java.io.File

/**
 * Archivo local descubierto dentro de un árbol SAF.
 */
data class ArchivoLocalSaf(
    val uriDocumento: Uri,
    val rutaRelativa: String,
    val subcarpetaRelativa: String,
    val nombre: String,
    val mimeType: String,
    val tamano: Long,
    val ultimaModificacion: Long
)

/**
 * Recorre directorios seleccionados con Storage Access Framework (ACTION_OPEN_DOCUMENT_TREE)
 * sin necesitar permisos amplios de almacenamiento.
 */
object ExploradorSaf {

    private val PROYECCION_DOC = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED
    )

    /**
     * Obtiene un nombre legible para mostrar al usuario a partir del URI de árbol SAF.
     */
    fun obtenerNombreCarpeta(context: Context, treeUri: Uri): String {
        try {
            val treeId = DocumentsContract.getTreeDocumentId(treeUri)
            if (treeId.startsWith("primary:")) {
                val rel = treeId.removePrefix("primary:").trim('/')
                if (rel.isNotEmpty()) return rel
                return "Almacenamiento interno"
            }
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeId)
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nombre = cursor.getString(0)
                    if (!nombre.isNullOrBlank()) return nombre
                }
            }
        } catch (_: Exception) {
        }
        return treeUri.lastPathSegment?.substringAfter(':') ?: "Carpeta local"
    }

    /**
     * Sugiere un nombre limpio de carpeta destino en Google Drive (último segmento del directorio).
     */
    fun sugerirNombreRemoto(nombreMostrar: String): String {
        val limpio = nombreMostrar.trim('/').substringAfterLast('/').trim()
        return limpio.ifEmpty { "Respaldo" }
    }

    /**
     * Intenta resolver una ruta local de almacenamiento primario para acelerar la detección
     * con FileObserver cuando el sistema concede acceso de lectura al directorio.
     */
    fun resolverDirectorioLocalSiExiste(treeUri: Uri): File? {
        return try {
            val treeId = DocumentsContract.getTreeDocumentId(treeUri)
            if (!treeId.startsWith("primary:")) return null
            val rel = treeId.removePrefix("primary:").trim('/')
            val base = Environment.getExternalStorageDirectory()
            val dir = if (rel.isEmpty()) base else File(base, rel)
            if (dir.exists() && dir.isDirectory && dir.canRead()) dir else null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Lista todos los archivos (no carpetas) dentro del árbol SAF indicado.
     */
    fun listarArchivos(
        context: Context,
        treeUri: Uri,
        incluirSubcarpetas: Boolean
    ): List<ArchivoLocalSaf> {
        val resultado = mutableListOf<ArchivoLocalSaf>()
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        recorrerNivel(context, treeUri, rootDocId, "", incluirSubcarpetas, resultado)
        return resultado
    }

    private fun recorrerNivel(
        context: Context,
        treeUri: Uri,
        parentDocId: String,
        prefijoRelativo: String,
        incluirSubcarpetas: Boolean,
        acumulado: MutableList<ArchivoLocalSaf>
    ) {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        context.contentResolver.query(childrenUri, PROYECCION_DOC, null, null, null)?.use { cursor ->
            val idxId = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val idxNombre = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val idxMime = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val idxTam = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val idxMod = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

            while (cursor.moveToNext()) {
                val docId = if (idxId >= 0) cursor.getString(idxId) else continue
                val nombre = if (idxNombre >= 0) cursor.getString(idxNombre) else continue
                if (nombre.isNullOrBlank() || nombre.startsWith(".")) continue

                val mime = if (idxMime >= 0) cursor.getString(idxMime).orEmpty() else ""
                val rutaRel = if (prefijoRelativo.isEmpty()) nombre else "$prefijoRelativo/$nombre"

                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    if (incluirSubcarpetas) {
                        recorrerNivel(context, treeUri, docId, rutaRel, true, acumulado)
                    }
                } else {
                    val tamano = if (idxTam >= 0 && !cursor.isNull(idxTam)) cursor.getLong(idxTam) else -1L
                    val mod = if (idxMod >= 0 && !cursor.isNull(idxMod)) cursor.getLong(idxMod) else 0L
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    acumulado.add(
                        ArchivoLocalSaf(
                            uriDocumento = docUri,
                            rutaRelativa = rutaRel,
                            subcarpetaRelativa = prefijoRelativo,
                            nombre = nombre,
                            mimeType = mime.ifBlank { "application/octet-stream" },
                            tamano = tamano,
                            ultimaModificacion = mod
                        )
                    )
                }
            }
        }
    }
}
