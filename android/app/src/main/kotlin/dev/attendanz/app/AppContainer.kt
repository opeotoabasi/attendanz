package dev.attendanz.app

import dev.attendanz.app.notify.ClassNotices
import dev.attendanz.app.notify.ClassWatcher
import dev.attendanz.app.notify.NoticeService
import android.app.Application
import dev.attendanz.app.auth.AuthRepository
import dev.attendanz.app.broadcast.BroadcastStatus
import dev.attendanz.app.checkin.ApiTransport
import dev.attendanz.app.checkin.AppDatabase
import dev.attendanz.app.checkin.RoomCheckinQueue
import dev.attendanz.app.checkin.isOnline
import dev.attendanz.app.data.Store
import dev.attendanz.app.device.DeviceRepository
import dev.attendanz.app.sound.SoundMode
import dev.attendanz.app.ui.ThemeMode
import dev.attendanz.app.ui.PdfFiles
import dev.attendanz.app.security.BiometricSigner
import dev.attendanz.app.security.DeviceKeyManager
import dev.attendanz.app.security.ForegroundActivity
import dev.attendanz.app.security.KeyMode
import dev.attendanz.app.net.Tokens
import dev.attendanz.app.net.ReportBody
import dev.attendanz.app.net.api
import dev.attendanz.app.net.buildApi
import dev.attendanz.app.prepared.PreparedRemote
import dev.attendanz.app.prepared.PreparedWorker
import dev.attendanz.app.prepared.PreparedSessions
import dev.attendanz.app.prepared.Sealer
import dev.attendanz.app.security.KeystoreCipher
import dev.attendanz.core.CheckinService
import dev.attendanz.core.ServerClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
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

    val notices = ClassNotices(app, api, store)

    val auth = AuthRepository(api, tokens, store, onSigningOut = {
        watcher.reset()
        notices.turnOff()
    }, onSignOut = {
        prepared.clear()
        PdfFiles.clear(app)
        PreparedWorker.cancelAll(app)
    })

    /** The signed-in user's id, set when the home screen opens. */
    @Volatile
    var userId: String? = null

    /** What this phone is broadcasting (BroadcastService writes, screens read). */
    val broadcast = MutableStateFlow<BroadcastStatus>(BroadcastStatus.Idle)

    /** A running session kept open longer: its id, and when it now closes. */
    val keptOpen = MutableStateFlow<Pair<String, Long>?>(null)

    /** Whether this phone plays the sound token while broadcasting; kept across restarts. */
    val soundMode = MutableStateFlow(SoundMode.OFF)

    fun setSoundMode(mode: SoundMode) {
        soundMode.value = mode
        scope.launch { store.setSoundMode(mode.wire) }
    }

    /** Bumped when Novac's page sends the student back to the app (ADR 0030). */
    val paymentReturned = MutableStateFlow(0)

    /** A sign-in code that arrived by link, until the sign-in screen takes it (ADR 0029). */
    val codeFromLink = MutableStateFlow<String?>(null)

    val theme = MutableStateFlow(ThemeMode.SYSTEM)

    fun setTheme(mode: ThemeMode) {
        theme.value = mode
        scope.launch { store.setTheme(mode.wire) }
    }

    val keys = DeviceKeyManager(app)
    val foreground = ForegroundActivity()
    val devices = DeviceRepository(api, keys, store)
    val signer = BiometricSigner(
        keys,
        foreground,
        mode = { userId?.let { devices.keyMode(it) } ?: KeyMode.BIOMETRIC },
        openKeyRegistered = { userId?.let { store.openKey(it) } ?: false },
    )

    /** Tells the student a class is open while this process lives (ADR 0033). */
    val watcher = ClassWatcher(
        scope = scope,
        notices = notices,
        signedIn = { tokens.signedIn && userId != null },
        activeSessions = { api { api.activeSessions() } },
        nowMillis = clock::nowMillis,
        appOpen = { foreground.current != null },
        show = { notice, lasts -> NoticeService.show(app, notice, lasts) },
        cancel = { id -> NoticeService.clear(app, id) },
    )

    val db = AppDatabase.open(app)

    /** Sessions made ahead for planned lectures, for starting with no internet (ADR 0018). */
    val prepared = PreparedSessions(
        dao = db.prepared(),
        remote = object : PreparedRemote {
            override suspend fun list() = api { api.preparedSessions() }

            override suspend fun report(sessionId: String, body: ReportBody) {
                api { api.reportSession(sessionId, body) }
            }
        },
        sealer = sealer("attendanz-prepared-v1"),
        nowMillis = clock::nowMillis,
    )
    val queue = RoomCheckinQueue(db.checkins(), sealer("attendanz-selfie-v1"))
    val checkins = CheckinService(
        deviceId = { userId?.let { devices.deviceId(it) } },
        signer = signer,
        transport = ApiTransport(api),
        queue = queue,
        isOnline = { isOnline(app) },
        clock = clock,
    )

    /** Encryption with a Keystore key that never leaves the phone. */
    private fun sealer(alias: String): Sealer {
        val cipher = KeystoreCipher(alias)
        return object : Sealer {
            override fun encrypt(plain: ByteArray) = cipher.encrypt(plain)

            override fun decrypt(data: ByteArray) = cipher.decrypt(data)
        }
    }

    /** Restore persisted state. Call once before showing anything. */
    suspend fun load() {
        savedOffset = store.clockOffset()
        clock.restore(savedOffset)
        tokens.refresh = store.refreshToken()
        soundMode.value = SoundMode.fromWire(store.soundMode())
        theme.value = ThemeMode.fromWire(store.theme())
    }
}
