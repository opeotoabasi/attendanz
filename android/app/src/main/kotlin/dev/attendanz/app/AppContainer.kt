package dev.attendanz.app

import android.app.Application
import dev.attendanz.app.auth.AuthRepository
import dev.attendanz.app.data.Store
import dev.attendanz.app.net.Tokens
import dev.attendanz.app.net.buildApi
import dev.attendanz.core.ServerClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.math.abs

/** Wires the app together by hand (no DI framework). One per process. */
class AppContainer(val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val store = Store(app)
    val clock = ServerClock()

    private val signedOutEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Fires when the server refuses the refresh token: the user must sign in again. */
    val signedOut: SharedFlow<Unit> = signedOutEvents

    val tokens = Tokens(
        persist = { refresh -> runBlocking(Dispatchers.IO) { store.setRefreshToken(refresh) } },
        onSignedOut = { signedOutEvents.tryEmit(Unit) },
    )

    @Volatile
    private var savedOffset = 0L

    val api = buildApi(BuildConfig.API_BASE_URL, tokens, clock) { offset ->
        if (abs(offset - savedOffset) > 250) {
            savedOffset = offset
            scope.launch { store.setClockOffset(offset) }
        }
    }

    val auth = AuthRepository(api, tokens, store)

    /** Restore persisted state. Call once before showing anything. */
    suspend fun load() {
        savedOffset = store.clockOffset()
        clock.restore(savedOffset)
        tokens.refresh = store.refreshToken()
    }
}
