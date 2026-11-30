package com.ea.synchide.nube

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import com.ea.synchide.datos.InfoCuentaGoogle
import com.ea.synchide.datos.PreferenciasSeguras
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Autenticación OAuth 2.0 con PKCE (RFC 7636 / RFC 8252) para Google Drive
 * sin dependencias externas, más refresco automático de tokens y consulta del perfil.
 */
class OAuthGoogle(private val context: Context) {

    private val prefs = PreferenciasSeguras(context)

    /**
     * Construye el Intent del navegador para iniciar sesión con Google mediante OAuth 2.0 + PKCE.
     */
    fun crearIntentAutorizacion(): Intent {
        val clientId = prefs.clientIdOAuth.trim()
        require(clientId.isNotEmpty()) { "Introduce primero tu Client ID de OAuth 2.0." }

        val redirectUri = prefs.redirectUriOAuth.trim().ifEmpty { PreferenciasSeguras.REDIRECT_URI_DEFECTO }
        val codeVerifier = generarCodigoAleatorio(64)
        val codeChallenge = calcularChallengeS256(codeVerifier)
        val state = generarCodigoAleatorio(24)

        prefs.pkceVerifierPendiente = codeVerifier
        prefs.oauthStatePendiente = state

        val url = Uri.parse(ENDPOINT_AUTH).buildUpon()
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", redirectUri)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", SCOPE_DRIVE)
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("prompt", "consent")
            .appendQueryParameter("code_challenge", codeChallenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)
            .build()

        return Intent(Intent.ACTION_VIEW, url).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
    }

    /**
     * Procesa la URI de retorno de Google OAuth e intercambia el código por access_token y refresh_token.
     * Debe llamarse en un hilo de fondo.
     */
    fun completarAutorizacion(uriRetorno: Uri): InfoCuentaGoogle {
        val error = uriRetorno.getQueryParameter("error")
        if (!error.isNullOrEmpty()) {
            val desc = uriRetorno.getQueryParameter("error_description") ?: error
            throw IllegalStateException("Autorización rechazada por Google: $desc")
        }

        val stateRecibido = uriRetorno.getQueryParameter("state").orEmpty()
        val stateEsperado = prefs.oauthStatePendiente
        if (stateEsperado.isNotEmpty() && stateRecibido != stateEsperado) {
            throw IllegalStateException("Estado OAuth inválido. Intenta iniciar sesión de nuevo.")
        }

        val code = uriRetorno.getQueryParameter("code")
            ?: throw IllegalStateException("Google no devolvió ningún código de autorización.")

        val verifier = prefs.pkceVerifierPendiente
        val clientId = prefs.clientIdOAuth.trim()
        val clientSecret = prefs.clientSecretOAuth.trim()
        val redirectUri = prefs.redirectUriOAuth.trim().ifEmpty { PreferenciasSeguras.REDIRECT_URI_DEFECTO }

        val parametros = linkedMapOf(
            "code" to code,
            "client_id" to clientId,
            "redirect_uri" to redirectUri,
            "grant_type" to "authorization_code",
            "code_verifier" to verifier
        )
        if (clientSecret.isNotEmpty()) {
            parametros["client_secret"] = clientSecret
        }

        val json = postFormulario(ENDPOINT_TOKEN, parametros)
        val access = json.optString("access_token")
        if (access.isEmpty()) {
            throw IllegalStateException("Google no devolvió un access_token válido.")
        }
        val refresh = json.optString("refresh_token")
        val expiresIn = json.optLong("expires_in", 3600L)

        prefs.modoAuthGoogle = PreferenciasSeguras.MODO_AUTH_OAUTH
        prefs.accessToken = access
        if (refresh.isNotEmpty()) {
            prefs.refreshToken = refresh
        }
        prefs.tokenExpiraEnMs = System.currentTimeMillis() + (expiresIn * 1000L)
        prefs.pkceVerifierPendiente = ""
        prefs.oauthStatePendiente = ""

        return consultarYGuardarPerfil(access)
    }

    /**
     * Guarda la sesión obtenida mediante el selector nativo de cuentas Gmail (Play Services Auth)
     * y consulta los datos de correo y cuota de Google Drive.
     */
    fun guardarSesionGmailNativo(correoElegido: String?, accessToken: String): InfoCuentaGoogle {
        val limpio = accessToken.trim()
        require(limpio.isNotEmpty()) { "Token de Gmail vacío." }

        val perfil = consultarYGuardarPerfil(limpio)
        prefs.modoAuthGoogle = PreferenciasSeguras.MODO_AUTH_GMAIL_NATIVO
        if (prefs.correoCuentaGoogle.isEmpty() && !correoElegido.isNullOrBlank()) {
            prefs.correoCuentaGoogle = correoElegido.trim()
        }
        prefs.accessToken = limpio
        prefs.refreshToken = ""
        // Los tokens emitidos por Play Services suelen durar ~60 min; renovamos antes de expirar
        prefs.tokenExpiraEnMs = System.currentTimeMillis() + 50L * 60_000L
        return perfil
    }

    /**
     * Guarda un token OAuth manual (por ejemplo obtenido desde OAuth 2.0 Playground)
     * y verifica que funciona consultando el perfil de Google Drive.
     */
    fun conectarConTokenManual(tokenAcceso: String, tokenRefresco: String = ""): InfoCuentaGoogle {
        val limpio = tokenAcceso.trim().removePrefix("Bearer ").trim()
        require(limpio.isNotEmpty()) { "Introduce un token de acceso válido." }

        val perfil = consultarYGuardarPerfil(limpio)
        prefs.modoAuthGoogle = PreferenciasSeguras.MODO_AUTH_MANUAL
        prefs.accessToken = limpio
        if (tokenRefresco.trim().isNotEmpty()) {
            prefs.refreshToken = tokenRefresco.trim()
        }
        prefs.tokenExpiraEnMs = System.currentTimeMillis() + 3500_000L
        return perfil
    }

    /**
     * Devuelve un access_token listo para usar, refrescándolo automáticamente si expiró
     * (mediante Play Services en modo Gmail nativo o refresh_token en OAuth PKCE).
     * Debe llamarse en un hilo de fondo.
     */
    @Synchronized
    fun obtenerTokenValido(): String {
        val actual = prefs.accessToken
        val expira = prefs.tokenExpiraEnMs
        val ahora = System.currentTimeMillis()

        if (actual.isNotEmpty() && (expira == 0L || ahora < expira - 60_000L)) {
            return actual
        }

        // Renovación silenciosa nativa para cuentas Gmail (Google Play Services Auth)
        if (prefs.modoAuthGoogle == PreferenciasSeguras.MODO_AUTH_GMAIL_NATIVO) {
            val correo = prefs.correoCuentaGoogle
            val nuevo = AuthGmailNativo.obtenerTokenSilencioso(context, correo)
            prefs.accessToken = nuevo
            prefs.tokenExpiraEnMs = System.currentTimeMillis() + 50L * 60_000L
            return nuevo
        }

        val refresh = prefs.refreshToken
        val clientId = prefs.clientIdOAuth.trim()
        if (refresh.isNotEmpty() && clientId.isNotEmpty()) {
            val parametros = linkedMapOf(
                "client_id" to clientId,
                "refresh_token" to refresh,
                "grant_type" to "refresh_token"
            )
            val secret = prefs.clientSecretOAuth.trim()
            if (secret.isNotEmpty()) {
                parametros["client_secret"] = secret
            }
            val json = postFormulario(ENDPOINT_TOKEN, parametros)
            val nuevoAccess = json.optString("access_token")
            if (nuevoAccess.isNotEmpty()) {
                val expiresIn = json.optLong("expires_in", 3600L)
                prefs.accessToken = nuevoAccess
                prefs.tokenExpiraEnMs = System.currentTimeMillis() + (expiresIn * 1000L)
                return nuevoAccess
            }
        }

        if (actual.isNotEmpty()) return actual
        throw IllegalStateException("No hay una cuenta de Google conectada o el token expiró.")
    }

    /**
     * Verifica la conexión activa contra Google Drive API v3 y actualiza los datos de cuota y correo.
     */
    fun probarConexion(): InfoCuentaGoogle {
        val token = obtenerTokenValido()
        return consultarYGuardarPerfil(token)
    }

    private fun consultarYGuardarPerfil(accessToken: String): InfoCuentaGoogle {
        val url = URL("https://www.googleapis.com/drive/v3/about?fields=user(emailAddress,displayName),storageQuota(usage,limit)")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val codigo = conn.responseCode
            val cuerpo = leerRespuesta(conn, codigo in 200..299)
            if (codigo !in 200..299) {
                throw IllegalStateException("Error de Google Drive ($codigo): ${extraerMensajeError(cuerpo)}")
            }
            val json = JSONObject(cuerpo)
            val user = json.optJSONObject("user")
            val quota = json.optJSONObject("storageQuota")
            val correo = user?.optString("emailAddress").orEmpty()
            val nombre = user?.optString("displayName").orEmpty()
            val uso = quota?.optString("usage")?.toLongOrNull() ?: 0L
            val limite = quota?.optString("limit")?.toLongOrNull() ?: 0L

            prefs.correoCuentaGoogle = correo
            prefs.nombreCuentaGoogle = nombre
            prefs.cuotaUsadaBytes = uso
            prefs.cuotaLimiteBytes = limite

            return InfoCuentaGoogle(
                correo = correo,
                nombre = nombre,
                usoBytes = uso,
                limiteBytes = limite
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun postFormulario(endpoint: String, campos: Map<String, String>): JSONObject {
        val cuerpoEnvio = campos.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }.toByteArray(Charsets.UTF_8)

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 25_000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            setFixedLengthStreamingMode(cuerpoEnvio.size)
        }
        try {
            conn.outputStream.use { it.write(cuerpoEnvio) }
            val codigo = conn.responseCode
            val texto = leerRespuesta(conn, codigo in 200..299)
            if (codigo !in 200..299) {
                throw IllegalStateException("Error OAuth ($codigo): ${extraerMensajeError(texto)}")
            }
            return JSONObject(texto)
        } finally {
            conn.disconnect()
        }
    }

    private fun generarCodigoAleatorio(bytes: Int): String {
        val buf = ByteArray(bytes)
        SecureRandom().nextBytes(buf)
        return Base64.encodeToString(buf, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    private fun calcularChallengeS256(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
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

    private fun extraerMensajeError(cuerpo: String): String {
        return try {
            val json = JSONObject(cuerpo)
            val errObj = json.optJSONObject("error")
            errObj?.optString("message")?.takeIf { it.isNotEmpty() }
                ?: json.optString("error_description").takeIf { it.isNotEmpty() }
                ?: json.optString("error").takeIf { it.isNotEmpty() }
                ?: cuerpo.take(180)
        } catch (_: Exception) {
            cuerpo.take(180)
        }
    }

    companion object {
        private const val ENDPOINT_AUTH = "https://accounts.google.com/o/oauth2/v2/auth"
        private const val ENDPOINT_TOKEN = "https://oauth2.googleapis.com/token"
        private const val SCOPE_DRIVE = "https://www.googleapis.com/auth/drive.file"
    }
}
