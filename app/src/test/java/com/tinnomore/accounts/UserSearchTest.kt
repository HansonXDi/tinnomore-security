package com.tinnomore.accounts

import com.tinnomore.data.account.UserSearch
import com.tinnomore.data.db.entity.User
import com.tinnomore.data.db.entity.UserRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UserSearchTest {
    private val jose = User(1, "José Pérez Muñoz", "12.340.678-K", "Jose.Perez@Example.com", "unused", UserRole.PATIENT)
    private val maria = User(2, "María González", "11111111-1", "maria@example.com", "unused", UserRole.SPECIALIST)
    private val similarlyNamed = User(3, "Otro paciente", "22222222-2", "otro.jose.perez@example.com", "unused", UserRole.PATIENT)
    private val users = listOf(jose, maria, similarlyNamed)

    @Test fun nameSearchIgnoresAccentsCaseOrderAndRepeatedWhitespace() {
        assertEquals(listOf(jose), UserSearch.filter(users, " PEREZ   jose "))
        assertEquals(listOf(jose), UserSearch.filter(users, "munoz"))
        assertEquals(listOf(maria), UserSearch.filter(users, "MARIA GONZALEZ"))
    }

    @Test fun rutSearchAcceptsFormattedPlainPartialAndLowercaseCheckDigit() {
        listOf("12.340.678-k", "12340678K", "12340678-k", "340678", "0").forEach { query ->
            assertEquals("RUT query: $query", listOf(jose), UserSearch.filter(users, query))
        }
        assertTrue(UserSearch.filter(users, "99.999.999-9").isEmpty())
    }

    @Test fun emailSearchSupportsFragmentsButCompleteAddressIsExact() {
        assertEquals(listOf(jose), UserSearch.filter(users, " JOSE.PEREZ@EXAMPLE.COM "))
        assertEquals(listOf(jose, similarlyNamed), UserSearch.filter(users, "perez@"))
        assertEquals(users, UserSearch.filter(users, "@EXAMPLE.COM"))
    }

    @Test fun emptyQueryPreservesDirectoryAndMissingDataDoesNotMatchNonemptyQuery() {
        assertEquals(users, UserSearch.filter(users, "  "))
        assertTrue(UserSearch.filter(users, "sin coincidencia").isEmpty())
        val restricted = jose.copy(name = "Paciente", rut = "", email = "")
        assertTrue(UserSearch.filter(listOf(restricted), "12340678K").isEmpty())
        assertTrue(UserSearch.filter(users, "---").isEmpty())
        assertTrue(UserSearch.filter(emptyList(), "José").isEmpty())
    }
}
