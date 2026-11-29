package com.tinnomore.data.account

import java.util.Locale

class AccountValidationException(message: String) : IllegalArgumentException(message)

/** Rules shared by registration and profile editing; no Android dependencies. */
object AccountValidation {
    const val PASSWORD_HINT = "Entre 12 y 128 caracteres, con mayúscula, minúscula, número y símbolo."
    fun normalizedEmail(value: String): String = value.trim().lowercase(Locale.ROOT)
    fun normalizedRut(value: String): String = value.trim()
        .replace(".", "").replace("-", "").replace(" ", "")
        .uppercase(Locale.ROOT).trimStart('0')

    fun name(value: String): String {
        val normalized = value.trim().replace(Regex("\\s+"), " ")
        if (normalized.length !in 2..100 || normalized.none { it.isLetter() }) {
            throw AccountValidationException("Ingresa tu nombre completo (entre 2 y 100 caracteres).")
        }
        return normalized
    }

    fun email(value: String): String {
        val normalized = normalizedEmail(value)
        val pattern = Regex("[a-z0-9!#\$%&'*+/=?^_`{|}~.-]+@[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+")
        val local = normalized.substringBefore('@')
        if (normalized.length > 254 || local.length > 64 || !pattern.matches(normalized) ||
            local.startsWith('.') || local.endsWith('.') || local.contains("..")) {
            throw AccountValidationException("Ingresa un correo electrónico válido.")
        }
        return normalized
    }

    fun rut(value: String): String {
        val normalized = normalizedRut(value)
        if (!Regex("[1-9][0-9]{0,7}[0-9K]").matches(normalized)) {
            throw AccountValidationException("Ingresa un RUT válido, incluyendo su dígito verificador.")
        }
        val body = normalized.dropLast(1)
        val sum = body.reversed().mapIndexed { i, digit -> digit.digitToInt() * (2 + i % 6) }.sum()
        val check = when (val remainder = 11 - sum % 11) {
            11 -> '0'
            10 -> 'K'
            else -> remainder.digitToChar()
        }
        if (normalized.last() != check) throw AccountValidationException("El dígito verificador del RUT no es válido.")
        return "$body-$check"
    }

    fun password(value: String) {
        if (value.length !in 12..128 || value.none { it.isUpperCase() } ||
            value.none { it.isLowerCase() } || value.none { it.isDigit() } ||
            value.none { !it.isLetterOrDigit() && !it.isWhitespace() }) {
            throw AccountValidationException("La contraseña no cumple los requisitos: $PASSWORD_HINT")
        }
    }

    fun confirmation(password: String, confirmation: String) {
        if (password != confirmation) throw AccountValidationException("Las contraseñas no coinciden.")
    }
}
