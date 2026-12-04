package io.github.jcrump97.promptdroid.engine.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EndpointPolicyTest {
    private fun ok(input: String): EndpointCheck.Ok {
        val r = EndpointPolicy.check(input)
        assertTrue("$input: $r", r is EndpointCheck.Ok)
        return r as EndpointCheck.Ok
    }

    private fun invalid(input: String): String {
        val r = EndpointPolicy.check(input)
        assertTrue("$input: $r", r is EndpointCheck.Invalid)
        return (r as EndpointCheck.Invalid).reason
    }

    @Test fun aLanAddressTypedWithoutSchemeBecomesHttpWithAWarning() {
        val r = ok("192.168.1.50:1234/v1")
        assertEquals("http://192.168.1.50:1234/v1", r.endpoint.baseUrl)
        assertTrue(r.endpoint.cleartext)
        assertEquals(EndpointPolicy.CLEARTEXT_WARNING, r.warning)
        assertEquals("http://192.168.1.50:1234/v1/models", r.endpoint.modelsUrl)
        assertEquals("http://192.168.1.50:1234/v1/chat/completions", r.endpoint.chatUrl)
    }

    @Test fun aMissingPathBecomesV1AndATrailingSlashGoes() {
        assertEquals("http://localhost:1234/v1", ok("localhost:1234").endpoint.baseUrl)
        assertEquals("http://10.0.0.2:11434/v1", ok("http://10.0.0.2:11434/v1/").endpoint.baseUrl)
        assertEquals("https://api.example.com/openai/v1", ok("https://API.example.com/openai/v1").endpoint.baseUrl)
    }

    @Test fun aPublicHostWithoutSchemeBecomesHttpsWithNoWarning() {
        val r = ok("api.example.com/v1")
        assertEquals("https://api.example.com/v1", r.endpoint.baseUrl)
        assertFalse(r.endpoint.cleartext)
        assertNull(r.warning)
    }

    @Test fun plainHttpIsRefusedOutsideTheLocalNetwork() {
        assertTrue(invalid("http://api.example.com/v1").contains("https://"))
        invalid("http://8.8.8.8:1234/v1")
        invalid("http://172.32.0.1/v1")
        invalid("http://100.128.0.1/v1")
        // A name can resolve anywhere, even one that sounds local.
        invalid("http://lmstudio.lan:1234/v1")
        invalid("http://192.168.1.50.nip.io/v1")
        // Shorthand IPv4 forms are names to a resolver, not literals.
        invalid("http://127.1/v1")
        invalid("http://0x7f.0.0.1/v1")
    }

    @Test fun everyLocalRangeMayUsePlainHttp() {
        listOf(
            "10.1.2.3", "127.0.0.1", "172.16.0.1", "172.31.255.255", "192.168.0.1", "169.254.1.1",
            "[::1]", "[fd12:3456::1]", "[fe80::1]", "[::ffff:192.168.1.5]",
        ).forEach { assertTrue(it, ok("http://$it:1234").endpoint.cleartext) }
        assertFalse(EndpointPolicy.isLocal("[2001:db8::1]"))
        assertFalse(EndpointPolicy.isLocal("[::ffff:8.8.8.8]"))
    }

    @Test fun carrierSharedAddressesNeedHttps() {
        // 100.64.0.0/10 is the carrier's network on mobile data, not the user's.
        listOf("100.64.0.1", "100.100.1.2", "100.127.255.255").forEach {
            assertFalse(it, EndpointPolicy.isLocal(it))
            invalid("http://$it:1234/v1")
            assertFalse(ok("https://$it:1234/v1").endpoint.cleartext)
        }
    }

    @Test fun httpsWorksAnywhere() {
        assertFalse(ok("https://192.168.1.50:1234/v1").endpoint.cleartext)
        assertFalse(ok("https://lmstudio.lan/v1").endpoint.cleartext)
    }

    @Test fun badAddressesSayWhy() {
        assertTrue(invalid("").contains("Enter"))
        assertTrue(invalid("ftp://host/v1").contains("http"))
        assertTrue(invalid("https://user:pw@api.example.com/v1").contains("API key"))
        assertTrue(invalid("https://api.example.com/v1?key=x").contains("?"))
        assertTrue(invalid("https://api.example.com/v1#x").contains("#"))
        assertTrue(invalid("http://local host/v1").contains("spaces"))
        invalid("https://:1234/v1")
        invalid("http://localhost:0/v1")
    }
}
