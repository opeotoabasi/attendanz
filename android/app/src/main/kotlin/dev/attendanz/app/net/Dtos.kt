package dev.attendanz.app.net

import dev.attendanz.core.CheckinPayload
import dev.attendanz.core.CheckinResult
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Request and response bodies, mirroring the backend's API (docs/api.md, /openapi.json).

@Serializable
data class EmailBody(val email: String)

@Serializable
data class NameBody(val name: String)

@Serializable
data class VerifyCodeBody(val email: String, val code: String, val consent: Boolean)

@Serializable
data class RefreshBody(@SerialName("refresh_token") val refreshToken: String)

@Serializable
data class TokensDto(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("expires_in") val expiresIn: Int,
)

@Serializable
data class MeDto(
    val id: String,
    val email: String,
    @SerialName("matric_no") val matricNo: String? = null,
    val name: String? = null,
    val role: String,
) {
    val isStudent: Boolean get() = role == "student"
}

@Serializable
data class ChallengeDto(val challenge: String, @SerialName("expires_at") val expiresAt: String)

@Serializable
data class BindDeviceBody(@SerialName("public_key") val publicKey: String, val attestation: List<String>?)

@Serializable
data class DeviceDto(
    @SerialName("device_id") val deviceId: String,
    val status: String,
    @SerialName("trust_flags") val trustFlags: List<String> = emptyList(),
    @SerialName("security_level") val securityLevel: String? = null,
)

@Serializable
data class CourseDto(
    val id: String,
    val code: String,
    val title: String,
    @SerialName("my_role") val myRole: String? = null,
    val confirmed: Boolean? = null,
) {
    /** Lecturers and class reps run sessions (ADR 0003). */
    val canRunSessions: Boolean get() = myRole == "lecturer" || myRole == "class_rep"
}

@Serializable
data class StartSessionBody(
    @SerialName("course_id") val courseId: String,
    val tier: String = "lecture",
    @SerialName("relay_enabled") val relayEnabled: Boolean = false,
)

/** Everything the broadcasting phone needs. Holds the session secret: never log it. */
@Serializable
data class BroadcastDto(
    @SerialName("session_id") val sessionId: String,
    @SerialName("short_id") val shortId: String,
    val secret: String,
    @SerialName("window_seconds") val windowSeconds: Int,
    @SerialName("server_time_ms") val serverTimeMs: Long,
    @SerialName("started_at") val startedAt: String,
    @SerialName("expires_at") val expiresAt: String,
    val tier: String,
    @SerialName("relay_enabled") val relayEnabled: Boolean,
    val confirmed: Boolean,
) {
    override fun toString(): String = "BroadcastDto(session=$sessionId, short=$shortId, secret=<hidden>)"
}

@Serializable
data class SessionDto(
    @SerialName("session_id") val sessionId: String,
    @SerialName("course_id") val courseId: String,
    @SerialName("course_code") val courseCode: String,
    @SerialName("course_title") val courseTitle: String,
    @SerialName("short_id") val shortId: String,
    val tier: String,
    @SerialName("started_at") val startedAt: String,
    @SerialName("expires_at") val expiresAt: String,
    @SerialName("ended_at") val endedAt: String? = null,
    val confirmed: Boolean,
)

@Serializable
data class AttendanceRowDto(
    @SerialName("checkin_id") val checkinId: String,
    val email: String,
    @SerialName("matric_no") val matricNo: String? = null,
    val name: String? = null,
    val status: String,
    val score: Int,
    val offline: Boolean,
    val flags: List<String>,
)

@Serializable
data class CheckinBatchBody(val checkins: List<CheckinPayload>)

@Serializable
data class CheckinBatchDto(val results: List<CheckinResult>)
