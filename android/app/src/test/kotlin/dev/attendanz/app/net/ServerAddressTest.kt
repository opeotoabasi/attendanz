package dev.attendanz.app.net

import com.sun.net.httpserver.HttpServer
import dev.attendanz.core.ServerClock
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress

/** Pointing a testing build at another server (a temporary tunnel address, say). */
class ServerAddressTest {
    private lateinit var server: HttpServer
    private var hits = 0

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/auth/me") { ex ->
            hits++
            val body = """{"id":"u1","email":"a@b","role":"student"}"""
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.length.toLong())
            ex.responseBody.use { it.write(body.toByteArray()) }
        }
        server.start()
    }

    @After
    fun stop() = server.stop(0)

    private fun here() = "http://127.0.0.1:${server.address.port}/"

    private fun tokens() = Tokens("a", "r", persist = {}, onSignedOut = {})

    @Test
    fun acceptsSecureAddressesAndOnlyLocalPlainOnes() {
        assertEquals("https://x-y.trycloudflare.com/", ServerAddress.parse("https://x-y.trycloudflare.com")?.toString())
        assertEquals("https://x-y.trycloudflare.com/", ServerAddress.parse("  https://x-y.trycloudflare.com/  ")?.toString())
        assertNotNull(ServerAddress.parse("http://127.0.0.1:8000"))
        assertNull(ServerAddress.parse("http://example.com")) // would send tokens in the clear
        assertNull(ServerAddress.parse("http://192.168.1.5:8000"))
        assertNull(ServerAddress.parse("https://example.com/api")) // paths are not ours to guess
        assertNull(ServerAddress.parse("https://user:pw@example.com"))
        assertNull(ServerAddress.parse("example.com"))
        assertNull(ServerAddress.parse(""))
    }

    @Test
    fun aReleaseBuildCannotBeRedirected() {
        val address = ServerAddress("https://api.example.com/", editable = false)
        assertTrue(address.change("https://evil.example.com")!!.contains("cannot change"))
        assertEquals("https://api.example.com/", address.text)
    }

    @Test
    fun aTestingBuildSendsRequestsToTheAddressItWasGiven() = runBlocking {
        // Built for a dead address, then pointed at the working one.
        val address = ServerAddress("http://127.0.0.1:1/", editable = true)
        val api = buildApi("http://127.0.0.1:1/", tokens(), ServerClock(), address) {}
        assertNull(address.change(here()))
        assertEquals("u1", api.me().id)
        assertEquals(1, hits)
    }

    @Test
    fun aBadAddressChangesNothing() {
        val address = ServerAddress("http://127.0.0.1:8000/", editable = true)
        assertNotNull(address.change("http://example.com"))
        assertEquals("http://127.0.0.1:8000/", address.text)
    }
}
