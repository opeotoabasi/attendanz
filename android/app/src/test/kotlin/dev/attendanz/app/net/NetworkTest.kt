package dev.attendanz.app.net

import com.sun.net.httpserver.HttpServer
import dev.attendanz.core.ServerClock
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/**
 * The client's sign-in token handling against a stand-in server (the JDK's HttpServer).
 * Refresh tokens rotate, and the real server treats a reused one as theft, so parallel
 * 401s must lead to exactly one refresh.
 */
class NetworkTest {
    private lateinit var server: HttpServer
    private val refreshCalls = AtomicInteger()
    private val usedRefreshTokens = Collections.synchronizedList(mutableListOf<String>())

    @Volatile private var validAccess = "access-2"

    @Volatile private var refreshWorks = true
    private var signedOut = 0
    private val persisted = mutableListOf<String?>()

    private fun tokens(access: String? = "access-1", refresh: String? = "refresh-1") =
        Tokens(access, refresh, persist = { persisted += it }, onSignedOut = { signedOut++ })

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = java.util.concurrent.Executors.newFixedThreadPool(8)
        server.createContext("/auth/me") { ex ->
            val ok = ex.requestHeaders.getFirst("Authorization") == "Bearer $validAccess"
            Thread.sleep(50) // let parallel requests overlap
            val body = if (ok) """{"id":"u1","email":"a@b","role":"student"}""" else """{"detail":"invalid"}"""
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(if (ok) 200 else 401, body.length.toLong())
            ex.responseBody.use { it.write(body.toByteArray()) }
        }
        server.createContext("/auth/refresh") { ex ->
            val n = refreshCalls.incrementAndGet()
            usedRefreshTokens += ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val (code, body) = if (refreshWorks) {
                validAccess = "access-${n + 1}"
                200 to """{"access_token":"access-${n + 1}","refresh_token":"refresh-${n + 1}","expires_in":900}"""
            } else {
                401 to """{"detail":"refresh token expired"}"""
            }
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(code, body.length.toLong())
            ex.responseBody.use { it.write(body.toByteArray()) }
        }
        server.start()
    }

    @After
    fun stop() = server.stop(0)

    private fun url() = "http://127.0.0.1:${server.address.port}/"

    @Test
    fun expiredAccessTokenIsRefreshedOnceAndRetried() = runBlocking {
        val t = tokens()
        val api = buildApi(url(), t, ServerClock()) {}
        assertEquals("u1", api.me().id)
        assertEquals(1, refreshCalls.get())
        assertEquals("access-2", t.access)
        assertEquals("refresh-2", t.refresh)
        assertEquals(listOf<String?>("refresh-2"), persisted)
    }

    @Test
    fun parallelUnauthorisedRequestsShareOneRefresh() = runBlocking {
        val t = tokens()
        val api = buildApi(url(), t, ServerClock()) {}
        val results = (1..6).map { async(kotlinx.coroutines.Dispatchers.IO) { api.me().id } }.awaitAll()
        assertEquals(List(6) { "u1" }, results)
        assertEquals("refresh token must never be sent twice", 1, refreshCalls.get())
        assertEquals(1, usedRefreshTokens.toSet().size)
    }

    @Test
    fun rejectedRefreshSignsOut() = runBlocking {
        refreshWorks = false
        val t = tokens()
        val api = buildApi(url(), t, ServerClock()) {}
        val error = runCatching { api { api.me() } }.exceptionOrNull() as ApiException
        assertEquals(401, error.code)
        assertNull(t.refresh)
        assertFalse(t.signedIn)
        assertEquals(1, signedOut)
        assertEquals(listOf<String?>(null), persisted)
    }

    @Test
    fun noRefreshTokenMeansNoRefresh() = runBlocking {
        val t = tokens(access = null, refresh = null)
        val api = buildApi(url(), t, ServerClock()) {}
        assertTrue(runCatching { api.me() }.isFailure)
        assertEquals(0, refreshCalls.get())
    }

    @Test
    fun dateHeaderSetsServerClock() = runBlocking {
        validAccess = "access-1"
        val clock = ServerClock { 0L } // the phone thinks it is 1970
        var reported: Long? = null
        val api = buildApi(url(), tokens(), clock) { reported = it }
        api.me() // the server's Date header carries the real time
        val error = clock.nowMillis() - System.currentTimeMillis()
        assertTrue("clock off by $error ms", kotlin.math.abs(error) <= 1_500)
        assertEquals(clock.offsetMillis, reported)
    }

    @Test
    fun unreachableServerIsReportedAsOffline() = runBlocking {
        val api = buildApi("http://127.0.0.1:1/", tokens(), ServerClock()) {}
        val error = runCatching { api { api.me() } }.exceptionOrNull() as ApiException
        assertTrue(error.offline)
    }

    @Test
    fun secretsHiddenFromToString() {
        assertFalse(tokens().toString().contains("refresh-1"))
        val b = BroadcastDto("s", "1a2b3c4d", "c2VjcmV0", 15, 0, "", "", "lecture", false, true)
        assertFalse(b.toString().contains("c2VjcmV0"))
    }
}
