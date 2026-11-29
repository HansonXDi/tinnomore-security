package com.tinnomore.ui.screen.auth

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.tinnomore.BuildConfig

/**
 * 0.5.8: "Continuar con Google" con Credential Manager.
 *
 * El teléfono solo obtiene un ID token firmado por Google; quien decide si la
 * cuenta existe es el servidor (POST api/v1/auth/google). Si la app se compila
 * sin `googleWebClientId`, el botón no aparece y todo funciona como antes.
 */
object GoogleSignIn {
    data class Account(val idToken: String, val email: String, val name: String)

    sealed class Result {
        data class Success(val account: Account) : Result()
        object Cancelled : Result()
        data class Failure(val message: String) : Result()
    }

    val enabled: Boolean get() = BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotBlank()

    /** [activityContext] debe ser la Activity (el selector de cuentas se muestra sobre ella). */
    suspend fun request(activityContext: Context): Result {
        if (!enabled) return Result.Failure("Iniciar sesión con Google no está configurado en esta versión.")
        val option = GetSignInWithGoogleOption.Builder(BuildConfig.GOOGLE_WEB_CLIENT_ID).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        return try {
            val credential = CredentialManager.create(activityContext).getCredential(activityContext, request).credential
            if (credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val google = GoogleIdTokenCredential.createFrom(credential.data)
                Result.Success(Account(google.idToken, google.id, google.displayName.orEmpty()))
            } else Result.Failure("Google devolvió una credencial que la app no reconoce.")
        } catch (e: GetCredentialCancellationException) {
            Result.Cancelled
        } catch (e: NoCredentialException) {
            Result.Failure("No hay cuentas de Google disponibles en este teléfono.")
        } catch (e: GoogleIdTokenParsingException) {
            Result.Failure("No se pudo leer la respuesta de Google. Intenta de nuevo.")
        } catch (e: GetCredentialException) {
            Result.Failure("No se pudo iniciar sesión con Google. Revisa tu conexión e intenta de nuevo.")
        }
    }
}
