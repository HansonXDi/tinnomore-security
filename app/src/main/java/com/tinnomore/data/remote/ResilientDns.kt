package com.tinnomore.data.remote

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * 0.5.10: algunas redes institucionales (como eduroam) filtran dominios en su DNS: responden
 * "no existe" o una IP privada de bloqueo. Si el DNS del sistema falla o entrega una IP que no
 * es pública, se pregunta por DNS cifrado (Cloudflare y luego Google). La conexión sigue usando
 * el nombre del servidor para TLS, así que el certificado se valida igual que siempre.
 * Si la red bloquea por otro medio (firewall o inspección TLS), esto no basta y la app lo explica.
 */
object ResilientDns : Dns {
    private val bootstrap by lazy {
        OkHttpClient.Builder().connectTimeout(4, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS).callTimeout(6, TimeUnit.SECONDS).build()
    }
    private val resolvers by lazy {
        listOf(
            DnsOverHttps.Builder().client(bootstrap).url("https://cloudflare-dns.com/dns-query".toHttpUrl())
                .bootstrapDnsHosts(ip(1, 1, 1, 1), ip(1, 0, 0, 1)).includeIPv6(false).build(),
            DnsOverHttps.Builder().client(bootstrap).url("https://dns.google/dns-query".toHttpUrl())
                .bootstrapDnsHosts(ip(8, 8, 8, 8), ip(8, 8, 4, 4)).includeIPv6(false).build()
        )
    }

    private fun ip(a: Int, b: Int, c: Int, d: Int): InetAddress = InetAddress.getByAddress(byteArrayOf(a.toByte(), b.toByte(), c.toByte(), d.toByte()))

    /** Una IP de bloqueo típica no es enrutable en internet (privada, local o 0.0.0.0). */
    fun looksBlocked(address: InetAddress): Boolean = address.isAnyLocalAddress || address.isLoopbackAddress ||
        address.isLinkLocalAddress || address.isSiteLocalAddress ||
        (address is Inet4Address && address.address[0].toInt() and 0xFF == 100 && (address.address[1].toInt() and 0xC0) == 64) // 100.64.0.0/10

    override fun lookup(hostname: String): List<InetAddress> = resolve(hostname, { Dns.SYSTEM.lookup(it) }, resolvers.map { r -> { h: String -> r.lookup(h) } })

    internal fun resolve(hostname: String, system: (String) -> List<InetAddress>, fallbacks: List<(String) -> List<InetAddress>>): List<InetAddress> {
        // Nombres locales (pruebas, emulador, red de desarrollo): nunca se consultan afuera.
        if (hostname == "localhost" || hostname.endsWith(".localhost") || hostname.endsWith(".local")) return system(hostname)
        val local = runCatching { system(hostname) }.getOrElse { emptyList() }
        val usable = local.filterNot(::looksBlocked)
        if (usable.isNotEmpty()) return usable
        for (fallback in fallbacks) {
            val answer = runCatching { fallback(hostname) }.getOrNull().orEmpty().filterNot(::looksBlocked)
            if (answer.isNotEmpty()) return answer
        }
        // Servidores de desarrollo en la red local: se respeta lo que diga el DNS del sistema.
        if (local.isNotEmpty()) return local
        throw UnknownHostException("No se pudo resolver $hostname")
    }
}
