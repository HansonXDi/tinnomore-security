package com.tinnomore.accounts

import com.tinnomore.data.account.AccountValidation
import com.tinnomore.data.account.AccountValidationException
import com.tinnomore.data.account.PasswordHasher
import org.junit.Assert.*
import org.junit.Test

class AccountValidationTest {
    @Test fun normalizesIdentityWithoutChangingPassword() {
        assertEquals("ana@example.com", AccountValidation.email(" Ana@Example.COM "))
        assertEquals("12345678-5", AccountValidation.rut("12.345.678-5"))
        assertEquals("11111111-1", AccountValidation.rut("11111111-1"))
        assertEquals("María José", AccountValidation.name("  María   José "))
        AccountValidation.password("UnaClave2026! ")
    }

    @Test fun rejectsInvalidRutEmailAndWeakCredentialsExplicitly() {
        fun rejects(fragment: String, action: () -> Unit) {
            try { action(); fail("Expected validation error") }
            catch (error: AccountValidationException) { assertTrue(error.message!!.contains(fragment)) }
        }
        rejects("verificador") { AccountValidation.rut("12345678-9") }
        rejects("RUT") { AccountValidation.rut("0-0") }
        rejects("correo") { AccountValidation.email("ana@") }
        rejects("correo") { AccountValidation.email("a..b@example.com") }
        rejects("requisitos") { AccountValidation.password("1234") }
        rejects("requisitos") { AccountValidation.password("sinmayuscula1!") }
        rejects("requisitos") { AccountValidation.password("SinSimbolos123") }
        rejects("no coinciden") { AccountValidation.confirmation("UnaClave2026!", "OtraClave2026!") }
    }

    @Test fun saltedPasswordHashesVerifyAndPreserveWhitespace() {
        val password = "UnaClave2026! "
        val first = PasswordHasher.hash(password)
        val second = PasswordHasher.hash(password)
        assertNotEquals(first, second)
        assertTrue(first.startsWith("pbkdf2-sha256\$600000\$"))
        assertFalse(first.contains(password))
        assertTrue(PasswordHasher.verify(password, first))
        assertFalse(PasswordHasher.verify(password.trim(), first))
        assertFalse(PasswordHasher.verify("OtraClave2026!", first))
    }

    @Test fun malformedHashFailsClosedAndLegacyVerificationStillWorks() {
        assertFalse(PasswordHasher.verify("x", "pbkdf2-sha256\$not-a-number\$broken"))
        assertFalse(PasswordHasher.verify("x", "pbkdf2-sha256\$2147483647\$broken\$broken"))
        assertTrue(PasswordHasher.verify("1234", "1234"))
        assertFalse(PasswordHasher.verify("4321", "1234"))
    }
}
