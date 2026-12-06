package com.quotapulse.app.data.network

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Socket

class CodexOAuthManagerTest {

    @Test
    fun `loopback server ignores preconnect and favicon then captures callback and returns deep link`() = runBlocking {
        val manager = CodexOAuthManager(secure = null)
        val session = OAuthFlowSession(
            authorizeUrl = "https://auth.openai.com/oauth/authorize",
            codeVerifier = "test_verifier_123",
            state = "expected_state_abc"
        )
        val testPort = 18455

        val captureDeferred = async {
            manager.awaitCallbackCode(session, timeoutMs = 5_000, port = testPort)
        }

        // Wait briefly for server bind
        delay(120)

        // 1. Speculative empty TCP preconnect (browser connects & immediately closes)
        Socket("127.0.0.1", testPort).close()

        // 2. /favicon.ico request should receive 404 and keep server alive
        val faviconStatus = sendRawHttpGet(testPort, "/favicon.ico").first
        assertTrue("Expected 404 for favicon, got: $faviconStatus", faviconStatus.contains("404"))

        // 3. Real /auth/callback request with code & state
        val (callbackStatus, callbackBody) = sendRawHttpGet(
            testPort,
            "/auth/callback?code=auth_code_999&state=expected_state_abc"
        )
        assertTrue(callbackStatus.contains("200"))
        assertTrue(
            "Expected deep link redirect in HTML",
            callbackBody.contains("quotapulse://oauth/codex?code=auth_code_999&state=expected_state_abc")
        )

        val capture = captureDeferred.await()
        assertEquals("auth_code_999", capture.code)
        assertEquals("expected_state_abc", capture.state)
        assertNull(capture.error)
    }

    @Test
    fun `describeTokenHttpError parses JSON error_description and detects Cloudflare challenge`() {
        val invalidGrant = CodexOAuthManager.describeTokenHttpError(
            code = 400,
            body = """{"error":"invalid_grant","error_description":"Authorization code expired"}"""
        )
        assertEquals("TOKEN FAIL · HTTP 400 · Authorization code expired", invalidGrant)

        val cfChallenge = CodexOAuthManager.describeTokenHttpError(
            code = 403,
            body = "<html><title>Just a moment...</title></html>",
            cfMitigated = "challenge"
        )
        assertTrue(cfChallenge.contains("Cloudflare"))
        assertTrue(cfChallenge.contains("WEB LOGIN"))
    }

    @Test
    fun `parseQueryParams decodes standard OAuth query parameters`() {
        val params = CodexOAuthManager.parseQueryParams("code=abc%2B123&state=xyz_789&scope=openid%20email")
        assertEquals("abc+123", params["code"])
        assertEquals("xyz_789", params["state"])
        assertEquals("openid email", params["scope"])
    }

    private fun sendRawHttpGet(port: Int, path: String): Pair<String, String> {
        Socket("127.0.0.1", port).use { sock ->
            sock.soTimeout = 3000
            sock.getOutputStream().apply {
                write("GET $path HTTP/1.1\r\nHost: localhost:$port\r\nConnection: close\r\n\r\n".toByteArray())
                flush()
            }
            val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
            val statusLine = reader.readLine().orEmpty()
            val rest = reader.readText()
            return statusLine to rest
        }
    }
}
