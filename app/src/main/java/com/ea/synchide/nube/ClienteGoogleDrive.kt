package com.ea.synchide.nube

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.ProtocolException
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/**
 * Cliente ligero para Google Drive REST API v3 sobre HttpURLConnection.
 * Soporta jerarquía de carpetas, subida multipart (archivos pequeños)
 * y subida reanudable por bloques (archivos grandes).
 */
class ClienteGoogleDrive(private val accessToken: String) {

    private val cacheCarpetas = HashMap<String, String>()

    /**
     * Busca o crea una carpeta en Google Drive dentro de [idPadre] (o en la raíz si es null).
     */
    fun asegurarCarpeta(nombre: String, idPadre: String? = null): String {
        val nombreLimpio = nombre.trim().ifEmpty { "SyncHide" }
        val claveCache = "${idPadre ?: "root"}/$nombreLimpio"
        cacheCarpetas[claveCache]?.let { return it }

        val existente = buscarCarpeta(nombreLimpio, idPadre)
        if (existente != null) {
            cacheCarpetas[claveCache] = existente
            return existente
        }

        val creada = crearCarpeta(nombreLimpio, idPadre)
        cacheCarpetas[claveCache] = creada
        return creada
    }

    /**
     * Asegura una ruta relativa de subcarpetas (ej. "2026/Vacaciones") dentro de [idCarpetaBase].
     */
    fun asegurarRutaSubcarpetas(rutaDirectorios: String, idCarpetaBase: String): String {
        if (rutaDirectorios.isBlank()) return idCarpetaBase
        var actual = idCarpetaBase
        for (segmento in rutaDirectorios.split('/').filter { it.isNotBlank() }) {
            actual = asegurarCarpeta(segmento, actual)
        }
        return actual
    }

    /**
     * Busca un archivo no eliminado por nombre exacto dentro de [idCarpetaPadre].
     */
    fun buscarArchivo(nombre: String, idCarpetaPadre: String): String? {
        val q = buildString {
            append("name = '").append(escaparConsulta(nombre)).append("'")
            append(" and '").append(escaparConsulta(idCarpetaPadre)).append("' in parents")
            append(" and mimeType != '").append(MIME_CARPETA).append("'")
            append(" and trashed = false")
        }
        return consultarPrimerId(q)
    }

    /**
     * Sube un archivo nuevo o actualiza el contenido de uno existente en Google Drive.
     * Devuelve el fileId remoto de Google Drive.
     */
    fun subirOActualizarArchivo(
        nombre: String,
        mimeType: String,
        idCarpetaPadre: String,
        idRemotoExistente: String?,
        tamanoBytes: Long,
        abrirEntrada: () -> InputStream?
    ): String {
        val mimeSeguro = mimeType.ifBlank { "application/octet-stream" }
        val idObjetivo = idRemotoExistente?.takeIf { it.isNotBlank() }
            ?: buscarArchivo(nombre, idCarpetaPadre)

        return if (tamanoBytes in 0..LIMITE_MULTIPART_BYTES && idObjetivo == null) {
            subirMultipartNuevo(nombre, mimeSeguro, idCarpetaPadre, abrirEntrada)
        } else {
            subirReanudable(nombre, mimeSeguro, idCarpetaPadre, idObjetivo, tamanoBytes, abrirEntrada)
        }
    }

    private fun buscarCarpeta(nombre: String, idPadre: String?): String? {
        val q = buildString {
            append("name = '").append(escaparConsulta(nombre)).append("'")
            append(" and mimeType = '").append(MIME_CARPETA).append("'")
            append(" and trashed = false")
            if (idPadre != null) {
                append(" and '").append(escaparConsulta(idPadre)).append("' in parents")
            } else {
                append(" and 'root' in parents")
            }
        }
        return consultarPrimerId(q)
    }

    private fun consultarPrimerId(query: String): String? {
        val urlStr = "$API_FILES?q=${URLEncoder.encode(query, "UTF-8")}&fields=files(id,name)&pageSize=1&spaces=drive"
        val conn = abrirConexion(urlStr, "GET")
        try {
            val codigo = conn.responseCode
            val cuerpo = leerRespuesta(conn, codigo in 200..299)
            if (codigo !in 200..299) {
                throw IllegalStateException("Error consultando Drive ($codigo): ${extraerError(cuerpo)}")
            }
            val archivos = JSONObject(cuerpo).optJSONArray("files") ?: return null
            return if (archivos.length() > 0) archivos.getJSONObject(0).optString("id").takeIf { it.isNotEmpty() } else null
        } finally {
            conn.disconnect()
        }
    }

    private fun crearCarpeta(nombre: String, idPadre: String?): String {
        val metadatos = JSONObject().apply {
            put("name", nombre)
            put("mimeType", MIME_CARPETA)
            if (idPadre != null) {
                put("parents", JSONArray().put(idPadre))
            }
        }
        val bytes = metadatos.toString().toByteArray(Charsets.UTF_8)
        val conn = abrirConexion("$API_FILES?fields=id", "POST").apply {
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setFixedLengthStreamingMode(bytes.size)
        }
        try {
            conn.outputStream.use { it.write(bytes) }
            val codigo = conn.responseCode
            val cuerpo = leerRespuesta(conn, codigo in 200..299)
            if (codigo !in 200..299) {
                throw IllegalStateException("No se pudo crear carpeta '$nombre' ($codigo): ${extraerError(cuerpo)}")
            }
            return JSONObject(cuerpo).getString("id")
        } finally {
            conn.disconnect()
        }
    }

    private fun subirMultipartNuevo(
        nombre: String,
        mimeType: String,
        idCarpetaPadre: String,
        abrirEntrada: () -> InputStream?
    ): String {
        val boundary = "synchide_${UUID.randomUUID().toString().replace("-", "")}"
        val metadatos = JSONObject().apply {
            put("name", nombre)
            put("parents", JSONArray().put(idCarpetaPadre))
        }.toString()

        val datosArchivo = abrirEntrada()?.use { entrada ->
            val baos = ByteArrayOutputStream()
            val buffer = ByteArray(16_384)
            var leido = entrada.read(buffer)
            while (leido != -1) {
                baos.write(buffer, 0, leido)
                leido = entrada.read(buffer)
            }
            baos.toByteArray()
        } ?: throw IllegalStateException("No se pudo leer el archivo local '$nombre'.")

        val cuerpoCompleto = ByteArrayOutputStream().apply {
            write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
            write("Content-Type: application/json; charset=UTF-8\r\n\r\n".toByteArray(Charsets.UTF_8))
            write(metadatos.toByteArray(Charsets.UTF_8))
            write("\r\n--$boundary\r\n".toByteArray(Charsets.UTF_8))
            write("Content-Type: $mimeType\r\n\r\n".toByteArray(Charsets.UTF_8))
            write(datosArchivo)
            write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
        }.toByteArray()

        val conn = abrirConexion("$API_UPLOAD?uploadType=multipart&fields=id", "POST").apply {
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
            setFixedLengthStreamingMode(cuerpoCompleto.size)
        }
        try {
            conn.outputStream.use { it.write(cuerpoCompleto) }
            val codigo = conn.responseCode
            val cuerpo = leerRespuesta(conn, codigo in 200..299)
            if (codigo !in 200..299) {
                throw IllegalStateException("Error subiendo '$nombre' ($codigo): ${extraerError(cuerpo)}")
            }
            return JSONObject(cuerpo).getString("id")
        } finally {
            conn.disconnect()
        }
    }

    private fun subirReanudable(
        nombre: String,
        mimeType: String,
        idCarpetaPadre: String,
        idRemotoExistente: String?,
        tamanoDeclarado: Long,
        abrirEntrada: () -> InputStream?
    ): String {
        val urlInicio = if (idRemotoExistente != null) {
            "$API_UPLOAD/$idRemotoExistente?uploadType=resumable&fields=id"
        } else {
            "$API_UPLOAD?uploadType=resumable&fields=id"
        }

        val metadatos = JSONObject().apply {
            put("name", nombre)
            if (idRemotoExistente == null) {
                put("parents", JSONArray().put(idCarpetaPadre))
            }
        }.toString().toByteArray(Charsets.UTF_8)

        val metodoInicial = if (idRemotoExistente != null) "PATCH" else "POST"
        val connSesion = abrirConexionConOverride(urlInicio, metodoInicial).apply {
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("X-Upload-Content-Type", mimeType)
            if (tamanoDeclarado > 0L) {
                setRequestProperty("X-Upload-Content-Length", tamanoDeclarado.toString())
            }
            setFixedLengthStreamingMode(metadatos.size)
        }

        val urlSubida = try {
            connSesion.outputStream.use { it.write(metadatos) }
            val codigo = connSesion.responseCode
            if (codigo !in 200..299) {
                val err = leerRespuesta(connSesion, false)
                throw IllegalStateException("No se pudo iniciar subida de '$nombre' ($codigo): ${extraerError(err)}")
            }
            connSesion.getHeaderField("Location")
                ?: throw IllegalStateException("Google Drive no devolvió URL de sesión reanudable.")
        } finally {
            connSesion.disconnect()
        }

        // Enviar el flujo del archivo por PUT hacia la sesión reanudable
        val entradaOriginal = abrirEntrada()
            ?: throw IllegalStateException("No se pudo abrir el archivo local '$nombre'.")

        entradaOriginal.use { raw ->
            val buffered = BufferedInputStream(raw, 65_536)
            val connPut = (URL(urlSubida).openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                doOutput = true
                connectTimeout = 25_000
                readTimeout = 120_000
                setRequestProperty("Authorization", "Bearer $accessToken")
                setRequestProperty("Content-Type", mimeType)
                if (tamanoDeclarado >= 0L) {
                    setFixedLengthStreamingMode(tamanoDeclarado)
                } else {
                    setChunkedStreamingMode(65_536)
                }
            }
            try {
                connPut.outputStream.use { salida ->
                    val buffer = ByteArray(65_536)
                    var leido = buffered.read(buffer)
                    while (leido != -1) {
                        salida.write(buffer, 0, leido)
                        leido = buffered.read(buffer)
                    }
                    salida.flush()
                }
                val codigo = connPut.responseCode
                val cuerpo = leerRespuesta(connPut, codigo in 200..299)
                if (codigo !in 200..299) {
                    throw IllegalStateException("Fallo subiendo '$nombre' ($codigo): ${extraerError(cuerpo)}")
                }
                return JSONObject(cuerpo).optString("id").ifEmpty { idRemotoExistente.orEmpty() }
            } finally {
                connPut.disconnect()
            }
        }
    }

    private fun abrirConexion(urlStr: String, metodo: String): HttpURLConnection {
        return (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = metodo
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Accept", "application/json")
        }
    }

    private fun abrirConexionConOverride(urlStr: String, metodo: String): HttpURLConnection {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = metodo
        } catch (_: ProtocolException) {
            conn.requestMethod = "POST"
            conn.setRequestProperty("X-HTTP-Method-Override", metodo)
        }
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("Authorization", "Bearer $accessToken")
        conn.setRequestProperty("Accept", "application/json")
        return conn
    }

    private fun escaparConsulta(valor: String): String {
        return valor.replace("\\", "\\\\").replace("'", "\\'")
    }

    private fun leerRespuesta(conn: HttpURLConnection, ok: Boolean): String {
        val stream = if (ok) conn.inputStream else (conn.errorStream ?: return "")
        BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { br ->
            val sb = StringBuilder()
            var linea = br.readLine()
            while (linea != null) {
                sb.append(linea)
                linea = br.readLine()
            }
            return sb.toString()
        }
    }

    private fun extraerError(cuerpo: String): String {
        return try {
            val json = JSONObject(cuerpo)
            json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotEmpty() }
                ?: cuerpo.take(180)
        } catch (_: Exception) {
            cuerpo.take(180)
        }
    }

    companion object {
        private const val API_FILES = "https://www.googleapis.com/drive/v3/files"
        private const val API_UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"
        private const val MIME_CARPETA = "application/vnd.google-apps.folder"
        private const val LIMITE_MULTIPART_BYTES = 4L * 1024L * 1024L // 4 MB
    }
}
