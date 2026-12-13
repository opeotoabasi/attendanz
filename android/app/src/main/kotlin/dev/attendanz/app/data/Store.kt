package dev.attendanz.app.data

import android.content.Context
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.attendanz.app.security.KeystoreCipher
import kotlinx.coroutines.flow.first

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "attendanz")

/** Small persistent settings. The refresh token is encrypted with a Keystore key. */
class Store(context: Context, private val cipher: KeystoreCipher = KeystoreCipher()) {
    private val ds = context.applicationContext.dataStore

    private object K {
        val REFRESH = stringPreferencesKey("refresh_token_enc")
        val PROFILE = stringPreferencesKey("profile_json")
        val DEVICE_ID = stringPreferencesKey("device_id")
        val DEVICE_KEY_MODE = stringPreferencesKey("device_key_mode")
        val DEVICE_OWNER = stringPreferencesKey("device_owner")
        val DEVICE_SELFIE = stringPreferencesKey("device_needs_selfie")
        val DEVICE_NEW = stringPreferencesKey("device_is_new")
        val DEVICE_OPEN_KEY = stringPreferencesKey("device_open_key")
        val CLOCK_OFFSET = longPreferencesKey("clock_offset_ms")
        val BROADCAST_SESSION = stringPreferencesKey("broadcast_session_id")
        val BROADCAST_LABEL = stringPreferencesKey("broadcast_label")
        val SOUND_MODE = stringPreferencesKey("sound_mode")
        val SERVER_URL = stringPreferencesKey("server_url")
        val SERVER_BUILT_IN = stringPreferencesKey("server_url_built_in")
        val NOTICES = stringPreferencesKey("class_notices")
    }

    suspend fun refreshToken(): String? {
        val enc = ds.data.first()[K.REFRESH] ?: return null
        return runCatching { String(cipher.decrypt(Base64.decode(enc, Base64.NO_WRAP)), Charsets.UTF_8) }.getOrNull()
    }

    suspend fun setRefreshToken(token: String?) = ds.edit { p ->
        if (token == null) {
            p.remove(K.REFRESH)
        } else {
            p[K.REFRESH] = Base64.encodeToString(cipher.encrypt(token.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        }
    }

    suspend fun profileJson(): String? = ds.data.first()[K.PROFILE]

    suspend fun setProfileJson(json: String?) = ds.edit { p -> if (json == null) p.remove(K.PROFILE) else p[K.PROFILE] = json }

    /** This phone's binding for [userId]: device id and key mode ("biometric" or "plain"). */
    suspend fun device(userId: String): Pair<String, String>? {
        val p = ds.data.first()
        if (p[K.DEVICE_OWNER] != userId) return null
        val id = p[K.DEVICE_ID] ?: return null
        return id to (p[K.DEVICE_KEY_MODE] ?: "biometric")
    }

    suspend fun setDevice(userId: String, id: String?, keyMode: String?) = ds.edit { p ->
        if (id == null) {
            p.remove(K.DEVICE_ID)
            p.remove(K.DEVICE_KEY_MODE)
            p.remove(K.DEVICE_OWNER)
        } else {
            p[K.DEVICE_ID] = id
            p[K.DEVICE_KEY_MODE] = keyMode ?: "biometric"
            p[K.DEVICE_OWNER] = userId
        }
        p.remove(K.DEVICE_OPEN_KEY) // a new binding starts without it
    }

    /** Whether the server wants a selfie with every check-in from this phone (ADR 0020). */
    suspend fun deviceNeedsSelfie(userId: String): Boolean {
        val p = ds.data.first()
        return p[K.DEVICE_OWNER] == userId && p[K.DEVICE_SELFIE] == "yes"
    }

    suspend fun setDeviceNeedsSelfie(needs: Boolean) = ds.edit { it[K.DEVICE_SELFIE] = if (needs) "yes" else "no" }

    /** A new phone on the account: it needs a selfie even in an Open class. */
    suspend fun deviceIsNew(userId: String): Boolean {
        val p = ds.data.first()
        return p[K.DEVICE_OWNER] == userId && p[K.DEVICE_NEW] == "yes"
    }

    suspend fun setDeviceIsNew(isNew: Boolean) = ds.edit { it[K.DEVICE_NEW] = if (isNew) "yes" else "no" }

    /** Whether the server holds this phone's key for Open classes. */
    suspend fun openKey(userId: String): Boolean {
        val p = ds.data.first()
        return p[K.DEVICE_OWNER] == userId && p[K.DEVICE_OPEN_KEY] == "yes"
    }

    suspend fun setOpenKey(registered: Boolean) = ds.edit { it[K.DEVICE_OPEN_KEY] = if (registered) "yes" else "no" }

    /** Whether this person wants to be told when a class opens: "on", "no", or null if never asked. */
    suspend fun notices(): String? = ds.data.first()[K.NOTICES]

    suspend fun setNotices(choice: String?) = ds.edit { p -> if (choice == null) p.remove(K.NOTICES) else p[K.NOTICES] = choice }

    suspend fun clockOffset(): Long = ds.data.first()[K.CLOCK_OFFSET] ?: 0L

    suspend fun setClockOffset(offset: Long) = ds.edit { it[K.CLOCK_OFFSET] = offset }

    /** The session this phone is broadcasting (so a restarted app can resume it). */
    suspend fun broadcast(): Pair<String, String>? {
        val p = ds.data.first()
        return p[K.BROADCAST_SESSION]?.let { it to (p[K.BROADCAST_LABEL] ?: "") }
    }

    suspend fun setBroadcast(sessionId: String?, label: String?) = ds.edit { p ->
        if (sessionId == null) {
            p.remove(K.BROADCAST_SESSION)
            p.remove(K.BROADCAST_LABEL)
        } else {
            p[K.BROADCAST_SESSION] = sessionId
            p[K.BROADCAST_LABEL] = label ?: ""
        }
    }

    /** Sign-out. The device binding stays (it is tied to its owner's account id), so the
     *  same student signing in again does not have to re-bind and go to review. */
    suspend fun clearAccount() = ds.edit { p ->
        p.remove(K.REFRESH)
        p.remove(K.PROFILE)
        p.remove(K.BROADCAST_SESSION)
        p.remove(K.BROADCAST_LABEL)
    }

    /** A server address chosen on a debug build (see ServerAddress); not part of the account. */
    /**
     * An address typed over the built-in one. It is forgotten once a build arrives with a
     * different built-in address: that is the newer decision.
     */
    suspend fun serverUrl(builtIn: String): String? {
        val p = ds.data.first()
        return p[K.SERVER_URL]?.takeIf { p[K.SERVER_BUILT_IN] == builtIn }
    }

    suspend fun setServerUrl(url: String, builtIn: String) = ds.edit { p ->
        p[K.SERVER_URL] = url
        p[K.SERVER_BUILT_IN] = builtIn
    }

    /** Whether this phone plays the sound token while broadcasting: "off", "near" or "audible". */
    suspend fun soundMode(): String? = ds.data.first()[K.SOUND_MODE]

    suspend fun setSoundMode(mode: String) = ds.edit { p -> p[K.SOUND_MODE] = mode }
}
