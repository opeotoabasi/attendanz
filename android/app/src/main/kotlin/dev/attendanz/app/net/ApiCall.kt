package dev.attendanz.app.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.ResponseBody
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

/** A failed API call, with a message fit to show the user. */
class ApiException(val code: Int?, message: String) : Exception(message) {
    val offline: Boolean get() = code == null
}

private val errorJson = Json { ignoreUnknownKeys = true }

/** FastAPI's {"detail": "..."} (or a validation list), else a generic message. */
fun errorDetail(code: Int, body: String?): String {
    val detail = runCatching { errorJson.parseToJsonElement(body ?: "").jsonObject["detail"] }.getOrNull()
    return when (detail) {
        is JsonPrimitive -> detail.content
        is JsonArray -> "The server could not accept that (error $code)."
        else -> when (code) {
            401 -> "Please sign in again."
            403 -> "You are not allowed to do that."
            404 -> "Not found."
            429 -> "Too many tries. Wait a few minutes."
            in 500..599 -> "The server had a problem. Try again shortly."
            else -> "Request failed (error $code)."
        }
    }
}

fun <T> Response<T>.errorMessage(): String = errorDetail(code(), errorBody()?.string())

/** The body of a file or picture download, with failures as [ApiException]. */
suspend fun download(call: suspend () -> Response<ResponseBody>): ByteArray = api {
    val r = call()
    if (!r.isSuccessful) throw ApiException(r.code(), r.errorMessage())
    r.body()?.bytes() ?: ByteArray(0)
}

/** Run an API call, turning network and HTTP failures into [ApiException]. */
suspend fun <T> api(block: suspend () -> T): T = try {
    block()
} catch (e: HttpException) {
    throw ApiException(e.code(), errorDetail(e.code(), e.response()?.errorBody()?.string()))
} catch (e: IOException) {
    throw ApiException(null, "Cannot reach the server. Check your connection.")
}

