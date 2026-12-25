package com.music.bitchord.data

import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.io.IOException
import java.net.InetAddress
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecureDnsTest {

    @Test
    fun normalizeCustomUrl_validatesHttpsAndRejectsUnsafeInputs() {
        assertEquals(
            "https://dns.nextdns.io/abc123",
            SecureDns.normalizeCustomUrl("  https://dns.nextdns.io/abc123  "),
        )
        assertEquals(
            "https://doh.example.com/dns-query",
            SecureDns.normalizeCustomUrl("https://doh.example.com/dns-query"),
        )
        assertNull(SecureDns.normalizeCustomUrl(""))
        assertNull(SecureDns.normalizeCustomUrl("   "))
        assertNull(SecureDns.normalizeCustomUrl("http://dns.google/dns-query"))
        assertNull(SecureDns.normalizeCustomUrl("https://user:pass@dns.google/dns-query"))
        assertNull(SecureDns.normalizeCustomUrl("https://dns.google/dns query"))
        assertNull(SecureDns.normalizeCustomUrl("not a url"))
    }

    @Test
    fun shouldBypassDoH_bypassesLocalLanIpLiteralsAndCustomHost() {
        val bypassed = listOf(
            "",
            "localhost",
            "LOCALHOST.",
            "api.localhost",
            "nas.local",
            "server.lan",
            "media.home",
            "box.home.arpa",
            "svc.internal",
            "printer.localdomain",
            "mediaserver",
            "127.0.0.1",
            "192.168.1.50",
            "10.0.0.1",
            "::1",
            "fe80::1",
        )
        bypassed.forEach { host ->
            assertTrue(SecureDns.shouldBypassDoH(host), "Expected bypass for '$host'")
        }

        assertTrue(
            SecureDns.shouldBypassDoH("dns.nextdns.io", customDoHHost = "dns.nextdns.io"),
            "Expected recursion guard bypass for custom DoH host",
        )
        assertFalse(SecureDns.shouldBypassDoH("music.youtube.com", customDoHHost = "dns.nextdns.io"))
        assertFalse(SecureDns.shouldBypassDoH("lh3.googleusercontent.com"))
    }

    @Test
    fun modeFromStored_handlesAllModesAndUnknownFallback() {
        SecureDnsMode.entries.forEach { mode ->
            assertEquals(mode, SecureDnsMode.fromStored(mode.name))
        }
        assertEquals(SecureDnsMode.OFF, SecureDnsMode.fromStored(null))
        assertEquals(SecureDnsMode.OFF, SecureDnsMode.fromStored(""))
        assertEquals(SecureDnsMode.OFF, SecureDnsMode.fromStored("UNKNOWN_FORK_MODE"))
    }

    @Test
    fun builtInPresets_haveValidHttpsEndpointsAndBootstrapIps() {
        val presets = listOf(
            SecureDnsMode.CLOUDFLARE,
            SecureDnsMode.GOOGLE,
            SecureDnsMode.QUAD9,
            SecureDnsMode.ADGUARD,
        )
        presets.forEach { preset ->
            val url = preset.endpointUrl
            assertNotNull(url, "${preset.name} must define endpointUrl")
            assertNotNull(SecureDns.normalizeCustomUrl(url), "${preset.name} endpointUrl must be valid HTTPS")
            assertTrue(preset.bootstrapIps.isNotEmpty(), "${preset.name} must define bootstrap IPs")
            preset.bootstrapIps.forEach { ip ->
                assertNotNull(InetAddress.getByName(ip), "${preset.name} bootstrap IP '$ip' must parse")
            }
        }
    }

    @Test
    fun resolver_usesDoHForPublicHosts_andBypassesLocalHosts() {
        val systemLookups = mutableListOf<String>()
        val fakeSystemDns = Dns { host ->
            systemLookups += host
            listOf(InetAddress.getByAddress(host, byteArrayOf(10, 0, 0, 2)))
        }
        var dohCalls = 0
        val mockDohClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                dohCalls++
                val request = chain.request()
                val queryBytes = request.body?.let { body ->
                    Buffer().also { body.writeTo(it) }.readByteArray()
                } ?: Base64.getUrlDecoder().decode(
                    requireNotNull(request.url.queryParameter("dns")) { "Missing ?dns= query parameter" },
                )
                val answerBytes = buildDnsAResponse(queryBytes, byteArrayOf(93, 184.toByte(), 216.toByte(), 34))
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_2)
                    .code(200)
                    .message("OK")
                    .body(answerBytes.toResponseBody("application/dns-message".toMediaType()))
                    .build()
            }
            .build()

        var configChanges = 0
        val resolver = SecureDnsResolver(
            systemDns = fakeSystemDns,
            bootstrapClientFactory = { mockDohClient },
            onConfigChanged = { configChanges++ },
        )

        // Default OFF uses system DNS.
        val offResult = resolver.lookup("music.youtube.com")
        assertEquals(listOf("10.0.0.2"), offResult.map { it.hostAddress })
        assertEquals(0, dohCalls)

        // Switch to Cloudflare -> triggers config change once; duplicate configure is a no-op.
        resolver.configure(SecureDnsMode.CLOUDFLARE)
        resolver.configure(SecureDnsMode.CLOUDFLARE)
        assertEquals(1, configChanges)

        // Public host resolves via DoH.
        val dohResult = resolver.lookup("music.youtube.com")
        assertTrue(dohCalls > 0)
        assertTrue(dohResult.any { it.hostAddress == "93.184.216.34" })

        // Local/LAN host still bypasses DoH and goes to system DNS.
        val dohCallsBeforeLan = dohCalls
        val lanResult = resolver.lookup("nas.local")
        assertEquals(dohCallsBeforeLan, dohCalls)
        assertEquals(listOf("10.0.0.2"), lanResult.map { it.hostAddress })
        assertTrue("nas.local" in systemLookups)
    }

    @Test
    fun resolver_fallsBackToSystemDnsWhenDoHFails() {
        val systemLookups = mutableListOf<String>()
        val fakeSystemDns = Dns { host ->
            systemLookups += host
            listOf(InetAddress.getByAddress(host, byteArrayOf(198.toByte(), 51, 100, 7)))
        }
        val failingDohClient = OkHttpClient.Builder()
            .addInterceptor { throw IOException("simulated captive portal / DoH blocked") }
            .build()

        val resolver = SecureDnsResolver(
            systemDns = fakeSystemDns,
            bootstrapClientFactory = { failingDohClient },
        )
        resolver.configure(SecureDnsMode.CUSTOM, "https://doh.example.com/dns-query")

        val result = resolver.lookup("music.youtube.com")
        assertEquals(listOf("198.51.100.7"), result.map { it.hostAddress })
        assertTrue("music.youtube.com" in systemLookups)
    }

    @Test
    fun resolver_rejectsPrivateRebindAnswersFromPublicDoH() {
        val fakeSystemDns = Dns { host ->
            listOf(InetAddress.getByAddress(host, byteArrayOf(198.toByte(), 51, 100, 9)))
        }
        val privateRebindDohClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val queryBytes = Buffer().also { request.body?.writeTo(it) }.readByteArray()
                // Malicious/poisoned DoH response returning RFC1918 192.168.1.50
                val answerBytes = buildDnsAResponse(queryBytes, byteArrayOf(192.toByte(), 168.toByte(), 1, 50))
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_2)
                    .code(200)
                    .message("OK")
                    .body(answerBytes.toResponseBody("application/dns-message".toMediaType()))
                    .build()
            }
            .build()

        val resolver = SecureDnsResolver(
            systemDns = fakeSystemDns,
            bootstrapClientFactory = { privateRebindDohClient },
        )
        resolver.configure(SecureDnsMode.CLOUDFLARE)

        // Private answer is rejected by DoH resolver -> falls back safely to system DNS.
        val result = resolver.lookup("music.youtube.com")
        assertEquals(listOf("198.51.100.9"), result.map { it.hostAddress })
    }

    @Test
    fun resolver_rejectsOversizedDohResponseWithoutOom() {
        val fakeSystemDns = Dns { host ->
            listOf(InetAddress.getByAddress(host, byteArrayOf(198.toByte(), 51, 100, 12)))
        }
        val oversizedDohClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val queryBytes = Buffer().also { request.body?.writeTo(it) }.readByteArray()
                // Valid DNS A-record response (198.51.100.99) padded past 64 KB with unknown content-length
                // to exercise the bounded streaming guard as well as the header check.
                val validAnswer = buildDnsAResponse(queryBytes, byteArrayOf(198.toByte(), 51, 100, 99))
                val padded = ByteArray((Rfc8484DohDns.MAX_DOH_RESPONSE_BYTES + 1024L).toInt())
                validAnswer.copyInto(padded)
                val streamingBody = object : okhttp3.ResponseBody() {
                    override fun contentType() = "application/dns-message".toMediaType()
                    override fun contentLength() = -1L
                    override fun source() = Buffer().write(padded)
                }
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_2)
                    .code(200)
                    .message("OK")
                    .body(streamingBody)
                    .build()
            }
            .build()

        val resolver = SecureDnsResolver(
            systemDns = fakeSystemDns,
            bootstrapClientFactory = { oversizedDohClient },
        )
        resolver.configure(SecureDnsMode.CLOUDFLARE)

        // Oversized DoH response must be rejected (never returning 198.51.100.99) -> falls back to system DNS.
        val result = resolver.lookup("music.youtube.com")
        assertEquals(listOf("198.51.100.12"), result.map { it.hostAddress })
    }

    @Test
    fun resolver_convertsInterruptedLookupToUnknownHostWithoutSystemFallback() {
        var systemFallbackCalled = false
        val fakeSystemDns = Dns { host ->
            systemFallbackCalled = true
            listOf(InetAddress.getByAddress(host, byteArrayOf(198.toByte(), 51, 100, 15)))
        }
        val slowDohClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Thread.sleep(2_000L)
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_2)
                    .code(503)
                    .message("Slow")
                    .body(ByteArray(0).toResponseBody("application/dns-message".toMediaType()))
                    .build()
            }
            .build()

        val resolver = SecureDnsResolver(
            systemDns = fakeSystemDns,
            bootstrapClientFactory = { slowDohClient },
        )
        resolver.configure(SecureDnsMode.CLOUDFLARE)

        Thread.currentThread().interrupt()
        try {
            var caughtUnknownHost = false
            try {
                resolver.lookup("music.youtube.com")
            } catch (_: java.net.UnknownHostException) {
                caughtUnknownHost = true
            }
            assertTrue(caughtUnknownHost, "Interrupted DoH lookup must throw UnknownHostException")
            assertTrue(Thread.currentThread().isInterrupted, "Interrupt flag must be preserved")
            assertFalse(systemFallbackCalled, "Interrupted lookup must not fall back to system DNS")
        } finally {
            Thread.interrupted()
        }
    }

    /**
     * Builds a minimal valid RFC 1035 / RFC 8484 DNS A-record response echoing the
     * incoming question section and answering with [ipv4] (or empty for AAAA queries).
     */
    private fun buildDnsAResponse(query: ByteArray, ipv4: ByteArray): ByteArray {
        val out = Buffer()
        // Transaction ID (2 bytes)
        out.writeByte(query.getOrElse(0) { 0 }.toInt())
        out.writeByte(query.getOrElse(1) { 0 }.toInt())
        // Flags: standard response, recursion available, NOERROR
        out.writeShort(0x8180)
        // QDCOUNT = 1
        out.writeShort(1)
        // Find end of QNAME to inspect QTYPE (A = 1, AAAA = 28)
        var idx = 12
        while (idx < query.size && query[idx].toInt() != 0) {
            idx += 1 + (query[idx].toInt() and 0xFF)
        }
        val qtypeOffset = idx + 1
        val qtype = if (qtypeOffset + 1 < query.size) {
            ((query[qtypeOffset].toInt() and 0xFF) shl 8) or (query[qtypeOffset + 1].toInt() and 0xFF)
        } else {
            1
        }
        val isARecord = qtype == 1
        // ANCOUNT, NSCOUNT, ARCOUNT
        out.writeShort(if (isARecord) 1 else 0)
        out.writeShort(0)
        out.writeShort(0)
        // Echo Question section verbatim
        val questionEnd = minOf(qtypeOffset + 4, query.size)
        out.write(query, 12, questionEnd - 12)
        if (isARecord) {
            // Answer: pointer to QNAME at offset 12 (0xC00C)
            out.writeShort(0xC00C)
            // TYPE A (1), CLASS IN (1), TTL 60s, RDLENGTH 4
            out.writeShort(1)
            out.writeShort(1)
            out.writeInt(60)
            out.writeShort(4)
            out.write(ipv4)
        }
        return out.readByteArray()
    }
}
