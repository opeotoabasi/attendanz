package dev.attendanz.app.net

import dev.attendanz.core.ServerClock
import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Holds the sign-in tokens. The access token lives in memory only; the refresh token is
 * persisted (encrypted) through [persist]. Tokens are never logged.
 */
class Tokens(
    @Volatile var access: String? = null,
    @Volatile var refresh: String? = null,
    private val persist: (refresh: String?) -> Unit,
    private val onSignedOut: () -> Unit,
) {
    val signedIn: Boolean get() = refresh != null

    fun set(t: TokensDto) {
        access = t.accessToken
        refresh = t.refreshToken
        persist(t.refreshToken)
    }

    fun clear() {
        access = null
        refresh = null
        persist(null)
        onSignedOut()
    }

    override fun toString(): String = "Tokens(<hidden>)"
}

/** Learns the server's clock from every response's Date header (ADR 0009). */
private class ServerTimeInterceptor(private val clock: ServerClock, private val onUpdate: (Long) -> Unit) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val sent = clock.wallMillis()
        val response = chain.proceed(chain.request())
        val received = clock.wallMillis()
        response.headers.getDate("Date")?.let {
            clock.observe(it.time, sent, received, precisionMillis = 1000)
            onUpdate(clock.offsetMillis)
        }
        return response
    }
}

private class BearerInterceptor(private val tokens: Tokens) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val access = tokens.access ?: return chain.proceed(chain.request())
        return chain.proceed(chain.request().newBuilder().header("Authorization", "Bearer $access").build())
    }
}

/**
 * On a 401, rotate the refresh token once and retry. Serialised: the server treats a
 * reused refresh token as theft and signs the user out everywhere, so two parallel
 * refreshes must never happen.
 */
private class RefreshAuthenticator(private val tokens: Tokens, private val refreshApi: () -> AttendanzApi) : Authenticator {
    private val lock = Any()

    override fun authenticate(route: Route?, response: Response): Request? {
        if (response.request.url.encodedPath.endsWith("/auth/refresh")) return null
        if (priorResponses(response) >= 2) return null
        synchronized(lock) {
            val sent = response.request.header("Authorization")?.removePrefix("Bearer ")
            val current = tokens.access
            if (current != null && current != sent) return withBearer(response.request, current) // refreshed meanwhile
            val refresh = tokens.refresh ?: return null
            val r = try {
                refreshApi().refresh(RefreshBody(refresh)).execute()
            } catch (e: IOException) {
                return null
            }
            val body = r.body()
            if (r.isSuccessful && body != null) {
                tokens.set(body)
                return withBearer(response.request, body.accessToken)
            }
            if (r.code() in 400..499) tokens.clear() // refresh token expired or revoked
            return null
        }
    }

    private fun withBearer(req: Request, token: String) = req.newBuilder().header("Authorization", "Bearer $token").build()

    private fun priorResponses(response: Response): Int {
        var n = 1
        var r = response.priorResponse
        while (r != null) {
            n++
            r = r.priorResponse
        }
        return n
    }
}

val apiJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

/** Builds the API client. No request/response logging: bodies carry tokens and secrets. */
fun buildApi(
    baseUrl: String,
    tokens: Tokens,
    clock: ServerClock,
    address: ServerAddress? = null,
    onClockUpdate: (Long) -> Unit,
): AttendanzApi {
    val converter = apiJson.asConverterFactory("application/json".toMediaType())
    val base = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .apply { address?.let { addInterceptor(ServerAddressInterceptor(it)) } }
        .addInterceptor(ServerTimeInterceptor(clock, onClockUpdate))
        .build()
    val plain = Retrofit.Builder().baseUrl(baseUrl).client(base).addConverterFactory(converter).build()
        .create(AttendanzApi::class.java)
    val authed = base.newBuilder()
        .addInterceptor(BearerInterceptor(tokens))
        .authenticator(RefreshAuthenticator(tokens) { plain })
        .build()
    return Retrofit.Builder().baseUrl(baseUrl).client(authed).addConverterFactory(converter).build()
        .create(AttendanzApi::class.java)
}
