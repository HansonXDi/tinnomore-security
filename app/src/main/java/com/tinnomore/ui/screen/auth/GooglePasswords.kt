package com.tinnomore.ui.screen.auth

import android.content.Context
import androidx.credentials.CreatePasswordRequest
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPasswordOption
import androidx.credentials.PasswordCredential
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import kotlinx.coroutines.CancellationException

/**
 * 0.5.12: integración con el Administrador de contraseñas de Google (Credential Manager).
 *
 * Funciona solo en el teléfono: no cambia la API ni necesita configurar nada en Google Cloud.
 * Después de iniciar sesión con contraseña, Android ofrece guardarla en la cuenta de Google;
 * después, «Usar contraseña de Google» la completa con un toque (también al reconectar).
 * La app no guarda la contraseña: la guarda Google, si la persona acepta.
 */
object GooglePasswords {
    sealed class Pick {
        data class Found(val email: String, val password: String) : Pick()
        object Cancelled : Pick()
        object None : Pick()
        data class Failure(val message: String) : Pick()
    }

    private const val PREFS = "google_passwords"
    private const val SAVED = "saved_emails"

    private fun key(email: String) = email.trim().lowercase()

    /** Ya se ofreció guardar este correo en este teléfono (para no preguntar en cada inicio de sesión). */
    fun alreadyOffered(context: Context, email: String): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(SAVED, emptySet())!!.contains(key(email))

    fun anyOffered(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(SAVED, emptySet())!!.isNotEmpty()

    private fun markOffered(context: Context, email: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val set = prefs.getStringSet(SAVED, emptySet())!!.toMutableSet().apply { add(key(email)) }
        prefs.edit().putStringSet(SAVED, set).apply()
    }

    /** [activity] debe ser la Activity: Android muestra ahí la hoja «¿Guardar contraseña?». */
    suspend fun offerSave(activity: Context, email: String, password: String) {
        if (email.isBlank() || password.isBlank() || alreadyOffered(activity, email)) return
        try {
            CredentialManager.create(activity).createCredential(activity, CreatePasswordRequest(key(email), password))
        } catch (e: CancellationException) {
            throw e
        } catch (e: CreateCredentialException) {
            // Rechazó guardar o no hay administrador de contraseñas: no es un error para la persona.
        } catch (e: Exception) {
            // Algunos teléfonos sin Google Play lanzan otras excepciones; tampoco bloquean el inicio de sesión.
        }
        markOffered(activity, email)
    }

    suspend fun pick(activity: Context): Pick = try {
        val request = GetCredentialRequest.Builder().addCredentialOption(GetPasswordOption()).build()
        when (val credential = CredentialManager.create(activity).getCredential(activity, request).credential) {
            is PasswordCredential -> Pick.Found(credential.id, credential.password)
            else -> Pick.None
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: GetCredentialCancellationException) {
        Pick.Cancelled
    } catch (e: NoCredentialException) {
        Pick.None
    } catch (e: GetCredentialException) {
        Pick.Failure("No se pudo abrir el Administrador de contraseñas de Google.")
    } catch (e: Exception) {
        Pick.Failure("Este teléfono no permite usar contraseñas guardadas en Google.")
    }

    const val NONE_MESSAGE = "No hay una contraseña de TinNoMore guardada en tu cuenta de Google. Inicia sesión una vez y acepta guardarla."
}
