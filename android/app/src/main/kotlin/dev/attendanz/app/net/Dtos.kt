package dev.attendanz.app.net

import dev.attendanz.core.CheckinPayload
import dev.attendanz.core.CheckinResult
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Request and response bodies, mirroring the backend's API (docs/api.md, /openapi.json).

@Serializable
data class EmailBody(
    val email: String,
    /** Asking to join with an address outside the school (ADR 0027). */
    @SerialName("no_school_email") val noSchoolEmail: Boolean = false,
)

@Serializable
data class JoinBody(
    val email: String,
    val code: String,
    val consent: Boolean,
    val name: String,
    @SerialName("matric_no") val matricNo: String,
    val photo: String,
) {
    override fun toString(): String = "JoinBody(<hidden>)"
}

/** Someone waiting for the class rep to approve their matric number. */
@Serializable
data class JoinRequestDto(
    @SerialName("user_id") val userId: String,
    val name: String? = null,
    val email: String,
    @SerialName("matric_no") val matricNo: String,
    @SerialName("school_email") val schoolEmail: Boolean,
    @SerialName("has_photo") val hasPhoto: Boolean,
    @SerialName("held_by") val heldBy: String? = null,
)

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
data class ConsentBody(
    val accept: Boolean,
    @SerialName("policy_version") val policyVersion: String,
)

@Serializable
data class MeDto(
    val id: String,
    val email: String,
    @SerialName("matric_no") val matricNo: String? = null,
    val name: String? = null,
    val role: String,
    /** False when the consent text changed since this person agreed (ADR 0019). */
    @SerialName("consent_current") val consentCurrent: Boolean = true,
    @SerialName("consent_policy_version") val consentPolicyVersion: String? = null,
    /** An account with no school email that no rep has approved yet. */
    @SerialName("waiting_for_rep") val waitingForRep: Boolean = false,
    /** In a demo class: may switch between student and rep, and add someone (ADR 0031). */
    val demo: Boolean = false,
) {
    val isStudent: Boolean get() = role == "student"
}

@Serializable
data class ChallengeDto(val challenge: String, @SerialName("expires_at") val expiresAt: String)

@Serializable
data class BindDeviceBody(
    @SerialName("public_key") val publicKey: String,
    val attestation: List<String>?,
    /** The key for Open classes, which needs no fingerprint (ADR 0024). */
    @SerialName("open_public_key") val openPublicKey: String? = null,
)

/** Adds that key to a phone bound before it existed; signed with the phone's check-in key. */
@Serializable
data class OpenKeyBody(
    @SerialName("device_id") val deviceId: String,
    @SerialName("public_key") val publicKey: String,
    val signature: String,
)

@Serializable
data class DeviceDto(
    @SerialName("device_id") val deviceId: String,
    val status: String,
    @SerialName("trust_flags") val trustFlags: List<String> = emptyList(),
    @SerialName("security_level") val securityLevel: String? = null,
    @SerialName("has_open_key") val hasOpenKey: Boolean = false,
)

// --- classes, courses, timetable (ADR 0013, 0014) -------------------------------------------

@Serializable
data class ClaimBody(val code: String)

@Serializable
data class ClassDto(
    val id: String,
    val dept: String,
    @SerialName("entry_year") val entryYear: Int,
    val name: String,
    @SerialName("department_name") val departmentName: String? = null,
    @SerialName("semester_start") val semesterStart: String? = null,
    @SerialName("semester_end") val semesterEnd: String? = null,
    @SerialName("my_role") val myRole: String,
    @SerialName("rep_name") val repName: String? = null,
    @SerialName("join_requests") val joinRequests: Int = 0,
) {
    val runs: Boolean get() = myRole == "rep" || myRole == "assistant"
    val isRep: Boolean get() = myRole == "rep"
}

@Serializable
data class ClassUpdateBody(
    val name: String? = null,
    /** The department's full name for printed registers; blank clears it. */
    @SerialName("department_name") val departmentName: String? = null,
    @SerialName("semester_start") val semesterStart: String? = null,
    @SerialName("semester_end") val semesterEnd: String? = null,
)

@Serializable
data class MemberDto(
    @SerialName("user_id") val userId: String,
    val email: String,
    @SerialName("matric_no") val matricNo: String? = null,
    val name: String? = null,
    val role: String,
    @SerialName("signed_up") val signedUp: Boolean,
)

@Serializable
data class CourseDto(
    val id: String,
    val code: String,
    val title: String,
    @SerialName("class_id") val classId: String,
    @SerialName("class_name") val className: String,
    val runs: Boolean,
    val takes: Boolean,
)

@Serializable
data class CourseBody(val code: String? = null, val title: String? = null)

@Serializable
data class CourseStudentDto(
    @SerialName("user_id") val userId: String,
    val email: String,
    @SerialName("matric_no") val matricNo: String? = null,
    val name: String? = null,
    val source: String,
    @SerialName("signed_up") val signedUp: Boolean,
)

@Serializable
data class StudentEmail(val email: String)

@Serializable
data class StudentsBody(val students: List<StudentEmail>)

@Serializable
data class StudentsResultDto(
    val added: Int,
    @SerialName("already_taking") val alreadyTaking: Int,
    @SerialName("invalid_emails") val invalidEmails: List<String>,
)

/** Times are "HH:MM" in Nigerian time; weekday is 1 (Monday) to 7 (Sunday). */
@Serializable
data class SlotBody(val weekday: Int, val start: String, val end: String, val venue: String? = null)

@Serializable
data class SlotDto(
    val id: String,
    @SerialName("course_id") val courseId: String,
    val weekday: Int,
    val start: String,
    val end: String,
    val venue: String? = null,
)

@Serializable
data class ExtraLectureBody(val date: String, val start: String, val end: String, val venue: String? = null)

@Serializable
data class LectureDto(
    val id: String,
    @SerialName("course_id") val courseId: String,
    @SerialName("course_code") val courseCode: String,
    @SerialName("course_title") val courseTitle: String,
    val date: String,
    @SerialName("starts_at") val startsAt: String,
    @SerialName("ends_at") val endsAt: String,
    val venue: String? = null,
    val extra: Boolean,
    val cancelled: Boolean,
    @SerialName("session_id") val sessionId: String? = null,
    val live: Boolean,
    val runs: Boolean,
    val takes: Boolean,
)

@Serializable
data class StartSessionBody(
    @SerialName("course_id") val courseId: String,
    /** The planned lecture; null starts an unscheduled session. */
    @SerialName("lecture_id") val lectureId: String? = null,
    val tier: String,
    @SerialName("relay_enabled") val relayEnabled: Boolean = false,
    /** How long students can check in; null until it is ended. */
    val minutes: Int? = null,
)

@Serializable
data class ExtendBody(val minutes: Int)

/** Where Google delivers notices to this phone. */
@Serializable
data class PushTokenBody(val token: String) {
    override fun toString(): String = "PushTokenBody(<hidden>)"
}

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
    @SerialName("lecture_id") val lectureId: String? = null,
) {
    override fun toString(): String = "BroadcastDto(session=$sessionId, short=$shortId, secret=<hidden>)"
}

/** A session made ahead for a planned lecture, with its secret (ADR 0018). Never log it. */
@Serializable
data class PreparedDto(
    @SerialName("session_id") val sessionId: String,
    @SerialName("short_id") val shortId: String,
    val secret: String,
    @SerialName("course_id") val courseId: String,
    @SerialName("course_code") val courseCode: String,
    @SerialName("course_title") val courseTitle: String,
    @SerialName("lecture_id") val lectureId: String,
    @SerialName("lecture_starts_at") val lectureStartsAt: String,
    @SerialName("lecture_ends_at") val lectureEndsAt: String,
    val venue: String? = null,
    @SerialName("max_session_seconds") val maxSessionSeconds: Long,
) {
    override fun toString(): String = "PreparedDto(session=$sessionId, course=$courseCode, secret=<hidden>)"
}

@Serializable
data class ReportBody(
    @SerialName("started_at") val startedAt: String,
    @SerialName("ended_at") val endedAt: String? = null,
)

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
    @SerialName("lecture_id") val lectureId: String? = null,
    /** My own check-in as the server has it (only in the list of open sessions). */
    @SerialName("my_status") val myStatus: String? = null,
    @SerialName("my_checkin_at") val myCheckinAt: String? = null,
) {
    /** Already in, perhaps not through this phone: whoever starts a class is (ADR 0023). */
    val checkedIn: Boolean get() = myStatus != null && myStatus != "rejected"
}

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

// --- attendance register, review and photos (ADR 0020) --------------------------------------

@Serializable
data class HeldSessionDto(
    @SerialName("session_id") val sessionId: String,
    @SerialName("started_at") val startedAt: String,
    val tier: String,
    val present: Int,
    @SerialName("to_review") val toReview: Int,
    @SerialName("not_accepted") val notAccepted: Int,
    /** A class taken on paper before Attendanz and entered afterwards (ADR 0037). */
    @SerialName("on_paper") val onPaper: Boolean = false,
)

/** A class taken before Attendanz: when it began, how long it ran, and who was there. */
@Serializable
data class PastClassBody(
    @SerialName("starts_at") val startsAt: String,
    val minutes: Int,
    @SerialName("user_ids") val userIds: List<String>,
)

@Serializable
data class RegisterRowDto(
    @SerialName("user_id") val userId: String,
    @SerialName("matric_no") val matricNo: String? = null,
    val name: String? = null,
    val email: String,
    /** "present", "to_review", "not_accepted" or "absent". */
    val state: String,
    val flags: List<String> = emptyList(),
    /** Set when a rep or assistant marked them present by hand (ADR 0025). */
    @SerialName("marked_by") val markedBy: String? = null,
    @SerialName("mark_reason") val markReason: String? = null,
    @SerialName("mark_note") val markNote: String? = null,
)

@Serializable
data class MarkBody(
    @SerialName("user_id") val userId: String,
    val reason: String,
    val note: String? = null,
)

/** A class I was marked present at by hand. */
@Serializable
data class MyMarkDto(
    @SerialName("started_at") val startedAt: String,
    @SerialName("marked_by") val markedBy: String? = null,
    val reason: String,
)

@Serializable
data class ReviewItemDto(
    @SerialName("checkin_id") val checkinId: String,
    @SerialName("course_code") val courseCode: String,
    @SerialName("course_title") val courseTitle: String,
    @SerialName("session_started_at") val sessionStartedAt: String,
    val tier: String,
    @SerialName("user_id") val userId: String,
    val name: String? = null,
    @SerialName("matric_no") val matricNo: String? = null,
    val email: String,
    val offline: Boolean,
    val flags: List<String>,
    /** Set when there is a selfie to look at. */
    val gesture: String? = null,
    @SerialName("has_enrolment_photo") val hasEnrolmentPhoto: Boolean,
    @SerialName("unsure_count") val unsureCount: Int,
)

@Serializable
data class VerdictBody(val verdict: String)

@Serializable
data class VerdictDto(val status: String, @SerialName("device_reverified") val deviceReverified: Boolean)

/** "none", "pending", "approved" or "rejected". */
@Serializable
data class PhotoStateDto(val status: String)

@Serializable
data class PhotoBody(val photo: String) {
    override fun toString(): String = "PhotoBody(<hidden>)"
}

@Serializable
data class DecisionBody(val approve: Boolean)

@Serializable
data class PendingPhotoDto(
    @SerialName("user_id") val userId: String,
    val name: String? = null,
    @SerialName("matric_no") val matricNo: String? = null,
    val email: String,
)

/** One student who has just checked in, for the rep's live screen. */
@Serializable
data class ArrivalDto(
    @SerialName("checkin_id") val checkinId: String,
    val name: String? = null,
    @SerialName("matric_no") val matricNo: String? = null,
    @SerialName("received_at") val receivedAt: String,
    /** "present", "to_review" or "not_accepted". */
    val state: String,
)

@Serializable
data class ArrivalsDto(
    val students: Int,
    @SerialName("checked_in") val checkedIn: Int,
    @SerialName("to_review") val toReview: Int,
    val arrivals: List<ArrivalDto> = emptyList(),
)

/** The student's own attendance in one course this semester. */
@Serializable
data class MyCourseDto(
    @SerialName("course_id") val courseId: String,
    val code: String,
    val title: String,
    val held: Int,
    val present: Int,
    @SerialName("to_review") val toReview: Int,
    val marked: List<MyMarkDto> = emptyList(),
) {
    /** Null until a class has been held. */
    val percent: Int? get() = if (held == 0) null else Math.round(100f * present / held)
}

/** A plan a student can pay for (ADR 0030). */
@Serializable
data class PlanOptionDto(val id: String, val label: String, val amount: Int)

@Serializable
data class PaymentDto(
    val reference: String,
    val plan: String,
    val amount: Int,
    val status: String,
    @SerialName("created_at") val createdAt: String,
    @SerialName("period_end") val periodEnd: String? = null,
)

/** "free" (reps), "trial", "paid" or "expired". */
@Serializable
data class MyPlanDto(
    val state: String,
    @SerialName("access_until") val accessUntil: String? = null,
    @SerialName("days_left") val daysLeft: Int? = null,
    @SerialName("can_pay") val canPay: Boolean = false,
    val plans: List<PlanOptionDto> = emptyList(),
    val payments: List<PaymentDto> = emptyList(),
    /** A payment started and not yet seen paid: offer "I have paid". */
    val unfinished: String? = null,
    /** Test keys on the server: no real money moves, and the screens say so. */
    @SerialName("test_mode") val testMode: Boolean = false,
)

/** [method] is "page" (Novac's page), "transfer" or "ussd" (our own screens). */
@Serializable
data class PlanBody(val plan: String, val method: String = "page", @SerialName("bank_code") val bankCode: String? = null)

/** A one-off account number for one payment. */
@Serializable
data class TransferDto(
    @SerialName("bank_name") val bankName: String,
    @SerialName("account_number") val accountNumber: String,
    @SerialName("account_name") val accountName: String,
    val amount: Double,
    @SerialName("expires_in_minutes") val expiresInMinutes: Int,
)

@Serializable
data class StartPaymentDto(
    val reference: String,
    @SerialName("checkout_url") val checkoutUrl: String? = null,
    val transfer: TransferDto? = null,
    val dial: String? = null,
)

@Serializable
data class BankDto(val code: String, val name: String)

/** The transfer screen as kept on the phone, so switching to a bank app does not lose it. */
@Serializable
data class SavedTransfer(val reference: String, val plan: String, val transfer: TransferDto, val expiresAtMillis: Long)

@Serializable
data class DemoStartBody(val email: String, val code: String, val name: String, val consent: Boolean)

@Serializable
data class RoleBody(val rep: Boolean)

// --- The admin stats screen (ADR 0035). Numbers only: no names, emails or photos. ---

@Serializable
data class AdminUnlockBody(val password: String) {
    override fun toString(): String = "AdminUnlockBody(<hidden>)"
}

/** The short pass a correct admin password buys. Kept in memory only. */
@Serializable
data class AdminPassDto(val token: String, @SerialName("expires_in") val expiresIn: Int) {
    override fun toString(): String = "AdminPassDto(<hidden>)"
}

@Serializable
data class StatDto(val label: String, val value: Double)

@Serializable
data class BucketDto(val start: String, val total: Int, val offline: Int)

/** How the server answered: an average, a 95th percentile (null: over a second) and the worst. */
@Serializable
data class RouteTimingDto(
    val route: String,
    val count: Int,
    @SerialName("avg_ms") val avgMs: Double,
    @SerialName("p95_ms") val p95Ms: Int? = null,
    @SerialName("max_ms") val maxMs: Int,
    val slow: Int,
    val errors: Int,
)

@Serializable
data class TimingBucketDto(
    val start: String,
    val count: Int,
    @SerialName("avg_ms") val avgMs: Double,
    @SerialName("p95_ms") val p95Ms: Int? = null,
    @SerialName("max_ms") val maxMs: Int,
    val slow: Int,
    val errors: Int,
)

@Serializable
data class CounterDto(val day: String, val count: Int)

@Serializable
data class AdminStatsDto(
    @SerialName("generated_at") val generatedAt: String,
    val day: String,
    @SerialName("interval_minutes") val intervalMinutes: Int,
    val overview: List<StatDto>,
    val checkins: List<BucketDto>,
    val routes: List<RouteTimingDto>,
    val timings: List<TimingBucketDto>,
    val counters: Map<String, List<CounterDto>>,
)
