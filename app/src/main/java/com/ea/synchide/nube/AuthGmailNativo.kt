package com.ea.synchide.nube

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Autenticación nativa con cuentas Gmail/Google del dispositivo mediante
 * Google Play Services Auth (AuthorizationClient) y el selector de cuentas de Android.
 */
object AuthGmailNativo {

    const val SCOPE_DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
    private const val TIPO_CUENTA_GOOGLE = "com.google"

    /**
     * Crea el Intent nativo de Android para elegir una cuenta Gmail/Google del teléfono.
     */
    fun crearIntentSelectorCuenta(correoActual: String? = null): Intent {
        val cuentaSeleccionada = correoActual
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { Account(it, TIPO_CUENTA_GOOGLE) }

        return AccountManager.newChooseAccountIntent(
            cuentaSeleccionada,
            null,
            arrayOf(TIPO_CUENTA_GOOGLE),
            null,
            null,
            null,
            null
        )
    }

    /**
     * Solicita a Google Play Services autorización para acceder a Google Drive con la cuenta elegida.
     */
    fun solicitarAutorizacion(
        activity: Activity,
        correoCuenta: String?,
        onTokenListo: (String) -> Unit,
        onRequiereResolucion: (PendingIntent) -> Unit,
        onError: (String) -> Unit
    ) {
        val peticion = construirPeticion(correoCuenta)
        Identity.getAuthorizationClient(activity)
            .authorize(peticion)
            .addOnSuccessListener { resultado ->
                if (resultado.hasResolution()) {
                    val pi = resultado.pendingIntent
                    if (pi != null) {
                        onRequiereResolucion(pi)
                    } else {
                        onError("Google solicitó confirmación, pero no devolvió la pantalla de permiso.")
                    }
                } else {
                    val token = resultado.accessToken
                    if (!token.isNullOrEmpty()) {
                        onTokenListo(token)
                    } else {
                        onError("Google no devolvió un token de acceso válido.")
                    }
                }
            }
            .addOnFailureListener { error ->
                onError(traducirErrorPlayServices(error))
            }
    }

    /**
     * Extrae el access_token del Intent devuelto tras aceptar la pantalla de permisos de Google.
     */
    fun extraerTokenDesdeResultado(activity: Activity, data: Intent?): String {
        if (data == null) {
            throw IllegalStateException("No se recibió respuesta de la autorización de Google.")
        }
        val resultado = Identity.getAuthorizationClient(activity)
            .getAuthorizationResultFromIntent(data)
        return resultado.accessToken
            ?.takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("No se pudo obtener el token de Google Drive.")
    }

    /**
     * Obtiene o renueva silenciosamente el access_token en segundo plano (servicios caliente/programado).
     * Debe llamarse siempre fuera del hilo principal.
     */
    fun obtenerTokenSilencioso(context: Context, correoCuenta: String): String {
        val peticion = construirPeticion(correoCuenta)
        val resultado = try {
            Tasks.await(
                Identity.getAuthorizationClient(context.applicationContext).authorize(peticion),
                20L,
                TimeUnit.SECONDS
            )
        } catch (e: Exception) {
            val causa = e.cause ?: e
            throw IllegalStateException(traducirErrorPlayServices(causa), causa)
        }

        if (resultado.hasResolution()) {
            throw IllegalStateException(
                "Tu cuenta Gmail necesita volver a confirmar permiso. Abre la pestaña Google y pulsa «Conectar con cuenta Gmail»."
            )
        }
        return resultado.accessToken
            ?.takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("No se pudo renovar el token de tu cuenta Gmail.")
    }

    /**
     * Calcula la huella SHA-1 del certificado que firma esta app instalada (formato AA:BB:...:ZZ)
     * para facilitar el alta única en Google Cloud Console.
     */
    fun obtenerHuellaSha1App(context: Context): String {
        return try {
            val pm = context.packageManager
            val certBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = info.signingInfo
                val firmantes = if (signingInfo != null && signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo?.signingCertificateHistory
                }
                firmantes?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray()
            } ?: return "No disponible"

            val digest = MessageDigest.getInstance("SHA-1").digest(certBytes)
            digest.joinToString(":") { byte -> "%02X".format(byte) }
        } catch (_: Exception) {
            "No disponible"
        }
    }

    private fun construirPeticion(correoCuenta: String?): AuthorizationRequest {
        val builder = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(SCOPE_DRIVE_FILE)))

        val correoLimpio = correoCuenta?.trim().orEmpty()
        if (correoLimpio.isNotEmpty()) {
            builder.setAccount(Account(correoLimpio, TIPO_CUENTA_GOOGLE))
        }
        return builder.build()
    }

    private fun traducirErrorPlayServices(error: Throwable): String {
        if (error is ApiException) {
            return when (error.statusCode) {
                CommonStatusCodes.DEVELOPER_ERROR ->
                    "Falta registrar com.ea.synchide y su huella SHA-1 en Google Cloud Console (credencial OAuth tipo Android) o activar Google Drive API."
                CommonStatusCodes.CANCELED ->
                    "Inicio de sesión cancelado."
                CommonStatusCodes.NETWORK_ERROR ->
                    "Error de red al conectar con Google Play Services."
                CommonStatusCodes.SIGN_IN_REQUIRED ->
                    "Debes iniciar sesión con una cuenta Gmail en el dispositivo."
                else ->
                    "Error de Google Play Services (código ${error.statusCode}): ${error.statusMessage ?: error.message ?: "desconocido"}"
            }
        }
        return error.message ?: "No se pudo autorizar la cuenta Gmail."
    }
}
