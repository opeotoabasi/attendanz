package dev.attendanz.app.ui

import android.app.Application
import com.sun.net.httpserver.HttpServer
import dev.attendanz.app.auth.AuthRepository
import dev.attendanz.app.data.Store
import dev.attendanz.app.net.Tokens
import dev.attendanz.app.net.buildApi
import dev.attendanz.core.ServerClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

/** A code handed over by the sign-in email's page (ADR 0029), against a stand-in server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SignInLinkTest {
    private lateinit var server: HttpServer
    private val verifyCalls = AtomicInteger()
    private val store = Store(RuntimeEnvironment.getApplication())

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        // A new account: the server asks for consent first.
        server.createContext("/auth/verify-code") { ex ->
            verifyCalls.incrementAndGet()
            val body = """{"detail":"consent_required"}"""
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(428, body.length.toLong())
            ex.responseBody.use { it.write(body.toByteArray()) }
        }
        server.start()
        runBlocking { store.setCodeAskedFor(null, 0) }
    }

    @After
    fun stop() = server.stop(0)

    private fun signIn(): SignInState {
        val tokens = Tokens(null, null, persist = {}, onSignedOut = {})
        val api = buildApi("http://127.0.0.1:${server.address.port}/", tokens, ServerClock()) {}
        return SignInState(CoroutineScope(Dispatchers.Unconfined), AuthRepository(api, tokens, store)) {}
    }

    private fun SignInState.use(code: String) = runBlocking {
        useCode(code)
        while (busy) delay(10)
    }

    @Test
    fun aLinkIsRefusedWhenThisPhoneAskedForNoCode() {
        val vm = signIn()
        vm.use("123456")
        assertEquals("Ask for a code on this phone first.", vm.error)
        assertEquals("", vm.code)
        assertEquals(0, verifyCalls.get())
    }

    @Test
    fun anOldRequestNoLongerCounts() {
        runBlocking { store.setCodeAskedFor("a@b.example", System.currentTimeMillis() - 16 * 60_000L) }
        val vm = signIn()
        vm.use("123456")
        assertEquals(0, verifyCalls.get())
    }

    @Test
    fun theAskedForCodeIsFilledInAndANewAccountStillHasToAgree() {
        runBlocking { store.setCodeAskedFor("a@b.example", System.currentTimeMillis()) }
        val vm = signIn()
        vm.use("123456")
        assertNull(vm.error)
        assertEquals("a@b.example", vm.email)
        assertEquals("123456", vm.code)
        assertTrue(vm.consentNeeded)
        vm.use("123456") // tapped again, box not ticked: nothing is sent
        assertEquals(1, verifyCalls.get())
    }

    @Test
    fun somethingThatIsNotACodeIsIgnored() {
        runBlocking { store.setCodeAskedFor("a@b.example", System.currentTimeMillis()) }
        val vm = signIn()
        vm.use("12ab56")
        assertEquals("", vm.code)
        assertEquals(0, verifyCalls.get())
    }
}
