package dev.attendanz.app.net

import okhttp3.ResponseBody
import retrofit2.Call
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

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

    @POST("auth/consent")
    suspend fun giveConsent(@Body body: ConsentBody): MeDto

    @PATCH("auth/me")
    suspend fun updateMe(@Body body: NameBody): MeDto

    @POST("auth/join")
    suspend fun join(@Body body: JoinBody): Response<TokensDto>

    /** "I am the class rep" (ADR 0028). */
    @POST("classes/start")
    suspend fun startAsRep(): ClassDto

    @GET("classes/{id}/join-requests")
    suspend fun joinRequests(@Path("id") classId: String): List<JoinRequestDto>

    @POST("classes/{id}/join-requests/{userId}")
    suspend fun decideJoin(@Path("id") classId: String, @Path("userId") userId: String, @Body body: DecisionBody): Response<Unit>

    @POST("devices/challenge")
    suspend fun deviceChallenge(): ChallengeDto

    @POST("devices")
    suspend fun bindDevice(@Body body: BindDeviceBody): DeviceDto

    @POST("devices/open-key")
    suspend fun addOpenKey(@Body body: OpenKeyBody): DeviceDto

    @GET("devices/current")
    suspend fun currentDevice(): Response<DeviceDto>

    // --- classes (ADR 0013) ---
    @POST("classes/claim")
    suspend fun claimClass(@Body body: ClaimBody): ClassDto

    /** 404 until the class rep has set the class up. */
    @GET("classes/mine")
    suspend fun myClass(): Response<ClassDto>

    @PATCH("classes/{id}")
    suspend fun updateClass(@Path("id") classId: String, @Body body: ClassUpdateBody): ClassDto

    @GET("classes/{id}/members")
    suspend fun classMembers(@Path("id") classId: String): List<MemberDto>

    @POST("classes/{id}/assistants")
    suspend fun addAssistant(@Path("id") classId: String, @Body body: EmailBody): MemberDto

    @DELETE("classes/{id}/assistants/{user}")
    suspend fun removeAssistant(@Path("id") classId: String, @Path("user") userId: String): Response<Unit>

    // --- courses ---
    @GET("courses")
    suspend fun courses(): List<CourseDto>

    @POST("classes/{id}/courses")
    suspend fun createCourse(@Path("id") classId: String, @Body body: CourseBody): CourseDto

    @PATCH("courses/{id}")
    suspend fun updateCourse(@Path("id") courseId: String, @Body body: CourseBody): CourseDto

    @GET("courses/{id}/students")
    suspend fun courseStudents(@Path("id") courseId: String): List<CourseStudentDto>

    @POST("courses/{id}/students")
    suspend fun addCourseStudents(@Path("id") courseId: String, @Body body: StudentsBody): StudentsResultDto

    @DELETE("courses/{id}/students/{user}")
    suspend fun removeCourseStudent(@Path("id") courseId: String, @Path("user") userId: String): Response<Unit>

    // --- timetable (ADR 0014) ---
    @GET("courses/{id}/slots")
    suspend fun slots(@Path("id") courseId: String): List<SlotDto>

    @POST("courses/{id}/slots")
    suspend fun addSlot(@Path("id") courseId: String, @Body body: SlotBody): SlotDto

    @PATCH("slots/{id}")
    suspend fun updateSlot(@Path("id") slotId: String, @Body body: SlotBody): SlotDto

    @DELETE("slots/{id}")
    suspend fun deleteSlot(@Path("id") slotId: String): Response<Unit>

    @POST("courses/{id}/lectures")
    suspend fun addExtraLecture(@Path("id") courseId: String, @Body body: ExtraLectureBody): LectureDto

    @POST("lectures/{id}/cancel")
    suspend fun cancelLecture(@Path("id") lectureId: String): LectureDto

    @POST("lectures/{id}/restore")
    suspend fun restoreLecture(@Path("id") lectureId: String): LectureDto

    @GET("lectures")
    suspend fun lectures(@Query("start") start: String? = null, @Query("days") days: Int = 7): List<LectureDto>

    @POST("sessions")
    suspend fun startSession(@Body body: StartSessionBody): BroadcastDto

    @GET("sessions/{id}/broadcast")
    suspend fun broadcast(@Path("id") sessionId: String): BroadcastDto

    @POST("sessions/{id}/extend")
    suspend fun extendSession(@Path("id") sessionId: String, @Body body: ExtendBody): SessionDto

    @PUT("me/push-token")
    suspend fun savePushToken(@Body body: PushTokenBody): Response<Unit>

    @DELETE("me/push-token")
    suspend fun forgetPushToken(): Response<Unit>

    @POST("sessions/{id}/end")
    suspend fun endSession(@Path("id") sessionId: String): SessionDto

    @GET("sessions/prepared")
    suspend fun preparedSessions(): List<PreparedDto>

    @POST("sessions/{id}/report")
    suspend fun reportSession(@Path("id") sessionId: String, @Body body: ReportBody): SessionDto

    @GET("sessions/running")
    suspend fun runningSessions(): List<SessionDto>

    @GET("sessions/active")
    suspend fun activeSessions(): List<SessionDto>

    @GET("sessions/{id}/checkins")
    suspend fun sessionCheckins(@Path("id") sessionId: String): List<AttendanceRowDto>

    @POST("checkins")
    suspend fun checkins(@Body body: CheckinBatchBody): CheckinBatchDto

    // --- attendance register ---
    @GET("courses/{id}/sessions")
    suspend fun heldSessions(@Path("id") courseId: String): List<HeldSessionDto>

    @GET("sessions/{id}/register")
    suspend fun sessionRegister(@Path("id") sessionId: String, @Query("order") order: String = "matric"): List<RegisterRowDto>

    @GET("sessions/{id}/arrivals")
    suspend fun arrivals(@Path("id") sessionId: String, @Query("after") after: String? = null): ArrivalsDto

    @POST("sessions/{id}/marks")
    suspend fun mark(@Path("id") sessionId: String, @Body body: MarkBody): RegisterRowDto

    @DELETE("sessions/{id}/marks/{userId}")
    suspend fun unmark(@Path("id") sessionId: String, @Path("userId") userId: String): Response<Unit>

    /** A class taken on paper before Attendanz (ADR 0037). */
    @POST("courses/{id}/past-classes")
    suspend fun addPastClass(@Path("id") courseId: String, @Body body: PastClassBody): HeldSessionDto

    @DELETE("courses/{id}/past-classes/{sessionId}")
    suspend fun removePastClass(@Path("id") courseId: String, @Path("sessionId") sessionId: String): Response<Unit>

    @POST("demo/request-code")
    suspend fun demoRequestCode(@Body body: EmailBody): Response<Unit>

    @POST("demo/start")
    suspend fun demoStart(@Body body: DemoStartBody): Response<TokensDto>

    @POST("demo/role")
    suspend fun demoRole(@Body body: RoleBody): Response<Unit>

    @POST("demo/invite")
    suspend fun demoInvite(@Body body: EmailBody): Response<Unit>

    @GET("me/plan")
    suspend fun myPlan(): MyPlanDto

    @POST("payments")
    suspend fun startPayment(@Body body: PlanBody): StartPaymentDto

    @GET("payments/ussd-banks")
    suspend fun ussdBanks(): List<BankDto>

    @GET("payments/{reference}")
    suspend fun payment(@Path("reference") reference: String): PaymentDto

    @POST("payments/{reference}/check")
    suspend fun checkPayment(@Path("reference") reference: String): PaymentDto

    @GET("me/attendance")
    suspend fun myAttendance(): List<MyCourseDto>

    @GET("sessions/{id}/register.csv")
    suspend fun sessionCsv(@Path("id") sessionId: String, @Query("order") order: String = "matric"): Response<ResponseBody>

    @GET("sessions/{id}/register.pdf")
    suspend fun sessionPdf(
        @Path("id") sessionId: String,
        @Query("absent") absent: Boolean = false,
        @Query("order") order: String = "matric",
    ): Response<ResponseBody>

    /** The one-sheet register: every student (by matric number or name), a tick for each class. */
    @GET("courses/{id}/sheet.pdf")
    suspend fun courseSheet(
        @Path("id") courseId: String,
        @Query("start") start: String? = null,
        @Query("order") order: String = "matric",
    ): Response<ResponseBody>

    @GET("courses/{id}/register.pdf")
    suspend fun coursePdf(
        @Path("id") courseId: String,
        @Query("start") start: String? = null,
        @Query("detail") detail: Boolean = false,
        @Query("absent") absent: Boolean = false,
        @Query("order") order: String = "matric",
    ): Response<ResponseBody>

    @GET("courses/{id}/register.csv")
    suspend fun courseCsv(@Path("id") courseId: String, @Query("order") order: String = "matric"): Response<ResponseBody>

    // --- review and photos (ADR 0020) ---
    @GET("reviews")
    suspend fun reviews(): List<ReviewItemDto>

    @GET("reviews/{id}/selfie")
    suspend fun selfie(@Path("id") checkinId: String): Response<ResponseBody>

    @POST("reviews/{id}")
    suspend fun decideReview(@Path("id") checkinId: String, @Body body: VerdictBody): VerdictDto

    @GET("me/photo")
    suspend fun myPhoto(): PhotoStateDto

    @GET("me/photo/image")
    suspend fun myPhotoImage(): Response<ResponseBody>

    @PUT("me/photo")
    suspend fun submitPhoto(@Body body: PhotoBody): PhotoStateDto

    @DELETE("me/photo")
    suspend fun deletePhoto(): Response<Unit>

    @GET("photos/pending")
    suspend fun pendingPhotos(): List<PendingPhotoDto>

    @GET("photos/{user}")
    suspend fun photo(@Path("user") userId: String): Response<ResponseBody>

    @POST("photos/{user}")
    suspend fun decidePhoto(@Path("user") userId: String, @Body body: DecisionBody): PhotoStateDto

    // --- the admin stats screen (ADR 0035) ---
    @POST("admin/unlock")
    suspend fun adminUnlock(@Body body: AdminUnlockBody): AdminPassDto

    @GET("admin/stats")
    suspend fun adminStats(
        @Header("X-Admin-Pass") pass: String,
        @Query("day") day: String? = null,
        @Query("interval") interval: Int = 30,
        @Query("session") session: String? = null,
    ): AdminStatsDto
}
