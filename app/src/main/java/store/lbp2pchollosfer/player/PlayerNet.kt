package store.lbp2pchollosfer.player

import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * Red del reproductor, copiada de La Tiendita de Fer (que va bien por IPTV): OkHttp con DNS de la operadora y,
 * si falla o no resuelve (las operadoras bloquean muchos dominios de los paneles), DNS seguro (DoH) de Cloudflare y Google.
 */
object PlayerNet {
    private val base0: OkHttpClient = OkHttpClient.Builder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val doh: List<DnsOverHttps> = listOf(
        DnsOverHttps.Builder().client(base0)
            .url("https://1.1.1.1/dns-query".toHttpUrl())
            .bootstrapDnsHosts(listOf(InetAddress.getByName("1.1.1.1"), InetAddress.getByName("1.0.0.1")))
            .includeIPv6(false).build(),
        DnsOverHttps.Builder().client(base0)
            .url("https://8.8.8.8/dns-query".toHttpUrl())
            .bootstrapDnsHosts(listOf(InetAddress.getByName("8.8.8.8"), InetAddress.getByName("8.8.4.4")))
            .includeIPv6(false).build()
    )

    private fun resolverDoh(host: String): List<InetAddress> {
        for (d in doh) {
            try {
                val r = d.lookup(host)
                if (r.isNotEmpty()) return r
            } catch (e: Exception) {
            }
        }
        throw UnknownHostException(host)
    }

    private val dnsResistente = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val s = try { Dns.SYSTEM.lookup(hostname) } catch (e: UnknownHostException) { emptyList() }
            return if (s.isNotEmpty()) s else resolverDoh(hostname)
        }
    }

    val client: OkHttpClient = base0.newBuilder()
        .dns(dnsResistente)
        .connectionPool(ConnectionPool(5, 30, TimeUnit.SECONDS))
        .connectTimeout(10000, TimeUnit.MILLISECONDS)
        .readTimeout(20000, TimeUnit.MILLISECONDS)
        .build()
}
