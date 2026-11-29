package com.tinnomore.remote

import com.google.gson.JsonParser
import com.tinnomore.data.remote.ResilientDns
import com.tinnomore.data.remote.apiMessage
import com.tinnomore.data.remote.text
import com.tinnomore.sprint3.ConnectionRow
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

/** 0.5.10: redes que filtran el dominio (eduroam) y respuestas del servidor con campos omitidos. */
class NetworkResilienceTest {
    private fun ip(vararg b: Int) = InetAddress.getByAddress(b.map { it.toByte() }.toByteArray())
    private val publicIp = ip(170, 239, 84, 248)

    @Test fun systemAnswerIsUsedWhenItIsPublic() {
        var asked = false
        val result = ResilientDns.resolve("api.tinnomore.xyz", { listOf(publicIp) }, listOf({ _ -> asked = true; emptyList() }))
        assertEquals(listOf(publicIp), result); assertFalse(asked)
    }

    @Test fun blockedNameFallsBackToEncryptedDns() {
        val result = ResilientDns.resolve("api.tinnomore.xyz", { throw UnknownHostException("filtrado") }, listOf({ _ -> listOf(publicIp) }))
        assertEquals(listOf(publicIp), result)
    }

    @Test fun sinkholeAddressFallsBackToEncryptedDns() {
        val result = ResilientDns.resolve("api.tinnomore.xyz", { listOf(ip(10, 0, 0, 1)) }, listOf({ _ -> throw RuntimeException("caído") }, { _ -> listOf(publicIp) }))
        assertEquals(listOf(publicIp), result)
    }

    @Test fun localDevelopmentServerKeepsItsPrivateAddress() {
        val lan = ip(192, 168, 1, 20)
        assertEquals(listOf(lan), ResilientDns.resolve("api.dev", { listOf(lan) }, listOf({ _ -> emptyList() })))
        var asked = false
        assertEquals(listOf(ip(127, 0, 0, 1)), ResilientDns.resolve("localhost", { listOf(ip(127, 0, 0, 1)) }, listOf({ _ -> asked = true; emptyList() })))
        assertFalse(asked)
    }

    @Test(expected = UnknownHostException::class) fun nothingResolvesStillFails() {
        ResilientDns.resolve("api.tinnomore.xyz", { throw UnknownHostException() }, listOf({ _ -> emptyList() }))
    }

    @Test fun networkErrorsExplainInstitutionalNetworks() {
        assertTrue(apiMessage(UnknownHostException()).contains("eduroam"))
        assertTrue(apiMessage(java.net.SocketTimeoutException()).contains("datos móviles"))
        assertTrue(apiMessage(javax.net.ssl.SSLHandshakeException("x")).contains("interceptó"))
        assertEquals("Sin conexión con el servidor. Tus registros locales se conservan.", apiMessage(java.io.IOException()))
    }

    @Test fun textReadsMissingAndNullFieldsAsNull() {
        val o = JsonParser.parseString("""{"a":"x","b":null,"n":5}""").asJsonObject
        assertEquals("x", o.text("a")); assertNull(o.text("b")); assertNull(o.text("c")); assertEquals("5", o.text("n"))
    }

    @Test fun connectionRowsToleratesOmittedOptionalFields() {
        val ok = JsonParser.parseString("""{"asignacion_id":"1","paciente_id":"p","especialista_id":"e","estado":"pending"}""").asJsonObject
        val row = ConnectionRow.from(ok)!!
        assertEquals("pending", row.state); assertEquals("", row.requester)
        val broken = JsonParser.parseString("""{"asignacion_id":"2","paciente_id":"p","especialista_id":null,"estado":"accepted"}""").asJsonObject
        assertNull(ConnectionRow.from(broken))
    }
}
