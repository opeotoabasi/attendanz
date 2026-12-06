package dev.attendanz.app.net

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Where the app finds the server. Release builds have one fixed address. A **debug** build
 * can be pointed at another one from the sign-in or home screen (for example a temporary
 * Cloudflare tunnel address), so a new tunnel does not mean rebuilding and reinstalling.
 * [editable] is false in release builds, so nothing can redirect a real app.
 */
class ServerAddress(initial: String, val editable: Boolean) {
    @Volatile
    var base: HttpUrl = parse(initial) ?: error("bad built-in server address")
        private set

    /** The address as shown to the person. */
    val text: String get() = base.toString()

    /** Change it. Null if it was accepted, else why not. A release build refuses every change. */
    fun change(input: String): String? {
        if (!editable) return "This version of the app cannot change the server address."
        val url = parse(input)
            ?: return "Enter a secure address like https://example.trycloudflare.com"
        base = url
        return null
    }

    companion object {
        /**
         * An address the app may talk to: https anywhere, or plain http only to this phone
         * itself (127.0.0.1 or localhost, used with `adb reverse`). No path, query or login.
         * A trailing slash is added.
         */
        fun parse(input: String): HttpUrl? {
            val url = input.trim().toHttpUrlOrNull() ?: return null
            val local = url.host == "127.0.0.1" || url.host == "localhost"
            val schemeOk = url.isHttps || (url.scheme == "http" && local)
            val plain = url.encodedPath == "/" && url.query == null && url.fragment == null &&
                url.username.isEmpty() && url.password.isEmpty()
            return if (schemeOk && plain) url else null
        }
    }
}

/** Sends every request to the current [ServerAddress], whatever address the client was built with. */
internal class ServerAddressInterceptor(private val address: ServerAddress) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!address.editable) return chain.proceed(request)
        val base = address.base
        val url = request.url.newBuilder().scheme(base.scheme).host(base.host).port(base.port).build()
        return chain.proceed(request.newBuilder().url(url).build())
    }
}
