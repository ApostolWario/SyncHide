package com.ea.synchide.sincronizacion

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileInputStream
import java.io.InputStream

/**
 * Archivo local descubierto dentro de un árbol SAF o ruta directa del almacenamiento.
 */
data class ArchivoLocalSaf(
    val uriDocumento: Uri,
    val rutaRelativa: String,
    val subcarpetaRelativa: String,
    val nombre: String,
    val mimeType: String,
    val tamano: Long,
    val ultimaModificacion: Long,
    val archivoLocalDirecto: File? = null
)

/**
 * Explora directorios seleccionados por Storage Access Framework (content://)
 * o rutas locales directas (path:DCIM/Camera) dentro del almacenamiento compartido.
 */
object ExploradorSaf {

    const val PREFIJO_RUTA_LOCAL = "path:"

    private val PROYECCION_DOC = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED
    )

    fun crearIdentificadorRutaLocal(rutaRelativa: String): String {
        val limpia = normalizarRutaRelativa(rutaRelativa)
        return PREFIJO_RUTA_LOCAL + limpia
    }

    fun esRutaLocalDirecta(uriOPath: String): Boolean = uriOPath.startsWith(PREFIJO_RUTA_LOCAL)

    fun normalizarRutaRelativa(ruta: String): String {
        return ruta.replace('\\', '/')
            .split('/')
            .filter { it.isNotBlank() && it != "." && it != ".." }
            .joinToString("/")
    }

    /**
     * Resuelve de forma segura una ruta relativa dentro de /storage/emulated/0 (sin salir de la raíz).
     */
    fun resolverArchivoEnAlmacenamiento(rutaRelativa: String): File {
        val raiz = Environment.getExternalStorageDirectory().canonicalFile
        val limpia = normalizarRutaRelativa(rutaRelativa)
        val destino = if (limpia.isEmpty()) raiz else File(raiz, limpia).canonicalFile
        val rutaRaiz = raiz.path
        require(destino.path == rutaRaiz || destino.path.startsWith("$rutaRaiz/")) {
            "Ruta fuera del almacenamiento permitido."
        }
        return destino
    }

    fun esArchivoTemporalSyncHide(nombre: String): Boolean {
        return nombre.endsWith(".synchide.tmp") || nombre.endsWith(".synchide.part")
    }

    fun deducirMimeType(nombreArchivo: String): String {
        val ext = nombreArchivo.substringAfterLast('.', "").lowercase()
        if (ext.isEmpty()) return "application/octet-stream"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: when (ext) {
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                "bmp" -> "image/bmp"
                "tif", "tiff" -> "image/tiff"
                "svg" -> "image/svg+xml"
                "heic", "heif" -> "image/heif"
                "dng" -> "image/x-adobe-dng"
                "mp4", "m4v" -> "video/mp4"
                "mkv" -> "video/x-matroska"
                "webm" -> "video/webm"
                "mov" -> "video/quicktime"
                "3gp" -> "video/3gpp"
                "avi" -> "video/x-msvideo"
                "flv" -> "video/x-flv"
                "wmv" -> "video/x-ms-wmv"
                "ts", "mts", "m2ts" -> "video/mp2t"
                "mpg", "mpeg" -> "video/mpeg"
                else -> "application/octet-stream"
            }
    }

    /**
     * Obtiene un nombre legible para mostrar al usuario a partir del URI SAF o path:.
     */
    fun obtenerNombreCarpeta(context: Context, treeUri: Uri): String {
        val raw = treeUri.toString()
        if (esRutaLocalDirecta(raw)) {
            val rel = raw.removePrefix(PREFIJO_RUTA_LOCAL).trim('/')
            return rel.ifEmpty { "Almacenamiento interno" }
        }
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
     * Extrae la ruta relativa dentro de /storage/emulated/0 si el identificador apunta a almacenamiento primario.
     */
    fun extraerRutaRelativaSiExiste(uriOPath: String): String? {
        if (esRutaLocalDirecta(uriOPath)) {
            return normalizarRutaRelativa(uriOPath.removePrefix(PREFIJO_RUTA_LOCAL))
        }
        return try {
            val treeId = DocumentsContract.getTreeDocumentId(Uri.parse(uriOPath))
            if (treeId.startsWith("primary:")) {
                normalizarRutaRelativa(treeId.removePrefix("primary:"))
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Sugiere un nombre limpio de carpeta destino en el dispositivo receptor (último segmento).
     */
    fun sugerirNombreRemoto(nombreMostrar: String): String {
        val limpio = nombreMostrar.trim('/').substringAfterLast('/').trim()
        return limpio.ifEmpty { "Respaldo" }
    }

    /**
     * Resuelve el File local correspondiente a un uriArbol (path: o SAF primary:).
     */
    fun resolverDirectorioLocalSiExiste(uriOPath: String): File? {
        if (esRutaLocalDirecta(uriOPath)) {
            return try {
                val dir = resolverArchivoEnAlmacenamiento(uriOPath.removePrefix(PREFIJO_RUTA_LOCAL))
                if (dir.exists() && dir.isDirectory) dir else null
            } catch (_: Exception) {
                null
            }
        }
        return resolverDirectorioLocalSiExiste(Uri.parse(uriOPath))
    }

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

    fun abrirEntradaArchivo(context: Context, archivo: ArchivoLocalSaf): InputStream? {
        if (archivo.archivoLocalDirecto != null) {
            return FileInputStream(archivo.archivoLocalDirecto)
        }
        return context.contentResolver.openInputStream(archivo.uriDocumento)
    }

    /**
     * Lista todos los archivos (no carpetas) dentro del directorio indicado (SAF o path:).
     */
    fun listarArchivos(
        context: Context,
        uriOPath: String,
        incluirSubcarpetas: Boolean
    ): List<ArchivoLocalSaf> {
        if (esRutaLocalDirecta(uriOPath)) {
            val dir = resolverArchivoEnAlmacenamiento(uriOPath.removePrefix(PREFIJO_RUTA_LOCAL))
            return listarArchivosEnDirectorio(dir, incluirSubcarpetas)
        }
        return listarArchivos(context, Uri.parse(uriOPath), incluirSubcarpetas)
    }

    fun listarArchivosEnDirectorio(
        directorio: File,
        incluirSubcarpetas: Boolean
    ): List<ArchivoLocalSaf> {
        val resultado = mutableListOf<ArchivoLocalSaf>()
        if (!directorio.exists() || !directorio.isDirectory) return resultado
        recorrerDirectorioFile(directorio, "", incluirSubcarpetas, resultado)
        return resultado
    }

    private fun recorrerDirectorioFile(
        dir: File,
        prefijoRelativo: String,
        incluirSubcarpetas: Boolean,
        acumulado: MutableList<ArchivoLocalSaf>
    ) {
        val hijos = dir.listFiles() ?: return
        for (hijo in hijos) {
            val nombre = hijo.name
            if (nombre.isBlank() || nombre == "." || nombre == ".." || esArchivoTemporalSyncHide(nombre)) continue
            val rutaRel = if (prefijoRelativo.isEmpty()) nombre else "$prefijoRelativo/$nombre"
            if (hijo.isDirectory) {
                if (incluirSubcarpetas) {
                    recorrerDirectorioFile(hijo, rutaRel, true, acumulado)
                }
            } else if (hijo.isFile) {
                acumulado.add(
                    ArchivoLocalSaf(
                        uriDocumento = Uri.fromFile(hijo),
                        rutaRelativa = rutaRel,
                        subcarpetaRelativa = prefijoRelativo,
                        nombre = nombre,
                        mimeType = deducirMimeType(nombre),
                        tamano = hijo.length(),
                        ultimaModificacion = hijo.lastModified(),
                        archivoLocalDirecto = hijo
                    )
                )
            }
        }
    }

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
                if (nombre.isNullOrBlank() || nombre == "." || nombre == ".." || esArchivoTemporalSyncHide(nombre)) continue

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
                            mimeType = mime.ifBlank { deducirMimeType(nombre) },
                            tamano = tamano,
                            ultimaModificacion = mod
                        )
                    )
                }
            }
        }
    }
}
