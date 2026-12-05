package dev.attendanz.app.net

import retrofit2.Call
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path

/** The backend's REST API (docs/api.md). */
interface AttendanzApi {
    @POST("auth/request-code")
    suspend fun requestCode(@Body body: EmailBody): Response<Unit>

    @POST("auth/verify-code")
    suspend fun verifyCode(@Body body: VerifyCodeBody): Response<TokensDto>

    /** Blocking on purpose: called from OkHttp's authenticator thread. */
    @POST("auth/refresh")
    fun refresh(@Body body: RefreshBody): Call<TokensDto>

    @GET("auth/me")
    suspend fun me(): MeDto

    @PATCH("auth/me")
    suspend fun updateMe(@Body body: NameBody): MeDto

    @POST("devices/challenge")
    suspend fun deviceChallenge(): ChallengeDto

    @POST("devices")
    suspend fun bindDevice(@Body body: BindDeviceBody): DeviceDto

    @GET("devices/current")
    suspend fun currentDevice(): Response<DeviceDto>

    @GET("courses")
    suspend fun courses(): List<CourseDto>

    @POST("sessions")
    suspend fun startSession(@Body body: StartSessionBody): BroadcastDto

    @GET("sessions/{id}/broadcast")
    suspend fun broadcast(@Path("id") sessionId: String): BroadcastDto

    @POST("sessions/{id}/end")
    suspend fun endSession(@Path("id") sessionId: String): SessionDto

    @GET("sessions/running")
    suspend fun runningSessions(): List<SessionDto>

    @GET("sessions/active")
    suspend fun activeSessions(): List<SessionDto>

    @GET("sessions/{id}/checkins")
    suspend fun sessionCheckins(@Path("id") sessionId: String): List<AttendanceRowDto>

    @POST("checkins")
    suspend fun checkins(@Body body: CheckinBatchBody): CheckinBatchDto
}
