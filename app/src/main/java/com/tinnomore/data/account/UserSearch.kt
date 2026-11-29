package com.tinnomore.data.account

import com.tinnomore.data.db.entity.User
import java.text.Normalizer
import java.util.Locale

/** Searches only the directory already authorized for the active administrator. */
object UserSearch {
    fun filter(users: List<User>, query: String): List<User> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return users
        val nameTerms = normalizedName(trimmed).split(Regex("\\s+"))
        val emailQuery = AccountValidation.normalizedEmail(trimmed)
        val completeEmail = runCatching { AccountValidation.email(emailQuery) }.isSuccess
        val rutQuery = if (trimmed.matches(Regex("[0-9kK.\\-\\s]+"))) {
            normalizedRut(trimmed).takeIf { it.isNotEmpty() }
        } else null
        return users.filter { user ->
            val email = AccountValidation.normalizedEmail(user.email)
            val name = normalizedName(user.name)
            nameTerms.all { name.contains(it) } ||
                (if (completeEmail) email == emailQuery else email.contains(emailQuery)) ||
                (rutQuery != null && normalizedRut(user.rut).contains(rutQuery))
        }
    }

    private fun normalizedName(value: String): String = Normalizer
        .normalize(value, Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
        .lowercase(Locale.ROOT)

    private fun normalizedRut(value: String): String = value
        .replace(Regex("[.\\-\\s]"), "")
        .uppercase(Locale.ROOT)
}
