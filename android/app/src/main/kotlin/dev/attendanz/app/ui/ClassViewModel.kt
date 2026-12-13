package dev.attendanz.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.os.SystemClock
import androidx.lifecycle.viewModelScope
import dev.attendanz.app.BuildConfig
import dev.attendanz.app.AppContainer
import dev.attendanz.app.net.download
import dev.attendanz.app.net.DecisionBody
import dev.attendanz.app.net.JoinRequestDto
import dev.attendanz.app.net.ApiException
import dev.attendanz.app.net.ClaimBody
import dev.attendanz.app.net.ClassDto
import dev.attendanz.app.net.ClassUpdateBody
import dev.attendanz.app.net.CourseBody
import dev.attendanz.app.net.CourseDto
import dev.attendanz.app.net.EmailBody
import dev.attendanz.app.net.LectureDto
import dev.attendanz.app.net.MemberDto
import dev.attendanz.app.net.api
import dev.attendanz.app.net.errorMessage
import kotlinx.coroutines.launch

sealed interface ClassState {
    data object Loading : ClassState

    /** The student's class rep has not set the class up yet. */
    data object NotSetUp : ClassState

    data class Ready(val klass: ClassDto) : ClassState

    data class Failed(val message: String) : ClassState
}

/** The student's class (ADR 0013), its courses, and the coming week's lectures (ADR 0014). */
class ClassViewModel(private val c: AppContainer) : ActionViewModel() {
    var state by mutableStateOf<ClassState>(ClassState.Loading)
        private set
    var courses by mutableStateOf<List<CourseDto>>(emptyList())
        private set
    var week by mutableStateOf<List<LectureDto>?>(null)
        private set
    var members by mutableStateOf<List<MemberDto>?>(null)
        private set

    val klass: ClassDto? get() = (state as? ClassState.Ready)?.klass

    private var refreshedAt = 0L

    init {
        refresh()
    }

    /** When the app comes back to the front: the rep may have set up the class or changed
     *  roles or the timetable meanwhile. */
    fun refreshIfStale() {
        if (SystemClock.elapsedRealtime() - refreshedAt > STALE_AFTER_MILLIS) refresh()
    }

    fun refresh() {
        refreshedAt = SystemClock.elapsedRealtime()
        viewModelScope.launch {
            state = try {
                val r = api { c.api.myClass() }
                when {
                    r.code() == 404 -> ClassState.NotSetUp
                    r.isSuccessful && r.body() != null -> ClassState.Ready(r.body()!!)
                    else -> ClassState.Failed(r.errorMessage())
                }
            } catch (e: ApiException) {
                if (state is ClassState.Ready) state else ClassState.Failed(e.message ?: "Offline.")
            }
            refreshSchedule()
        }
    }

    fun refreshSchedule() {
        viewModelScope.launch {
            try {
                courses = api { c.api.courses() }
                week = api { c.api.lectures(days = 7) }
            } catch (e: ApiException) {
                if (week == null) message = e.message
            }
        }
    }

    /** Say you are the rep of your own class; refused if it already has one. */
    fun startAsRep() = act {
        state = ClassState.Ready(api { c.api.startAsRep() })
        refreshSchedule()
    }

    /** The message with the class's invite link, ready for the class group (ADR 0028). */
    fun inviteMessage(k: ClassDto): String =
        "Join ${k.name} on Attendanz: ${BuildConfig.API_BASE_URL}join/${k.dept.lowercase()}-${k.entryYear}"

    fun claim(code: String) = act {
        state = ClassState.Ready(api { c.api.claimClass(ClaimBody(code.trim())) })
        refreshSchedule()
    }

    fun rename(name: String) = withClass { k -> state = ClassState.Ready(api { c.api.updateClass(k.id, ClassUpdateBody(name = name)) }) }

    fun setDepartmentName(name: String) = withClass { k ->
        state = ClassState.Ready(api { c.api.updateClass(k.id, ClassUpdateBody(departmentName = name.trim())) })
    }

    /** Dates as "YYYY-MM-DD". Lectures are re-planned between them. */
    fun setSemester(start: String, end: String) = withClass { k ->
        state = ClassState.Ready(api { c.api.updateClass(k.id, ClassUpdateBody(semesterStart = start, semesterEnd = end)) })
        refreshSchedule()
    }

    fun loadMembers() = withClass { k ->
        members = api { c.api.classMembers(k.id) }
        requests = api { c.api.joinRequests(k.id) }
    }

    /** People waiting for their matric number to be approved (ADR 0027). */
    var requests by mutableStateOf<List<JoinRequestDto>>(emptyList())
        private set
    var faces by mutableStateOf<Map<String, ByteArray>>(emptyMap())
        private set

    fun showFace(userId: String) = act {
        faces = faces + (userId to download { c.api.photo(userId) })
    }

    fun decide(userId: String, approve: Boolean) = withClass { k ->
        val r = api { c.api.decideJoin(k.id, userId, DecisionBody(approve)) }
        if (!r.isSuccessful) throw ApiException(r.code(), r.errorMessage())
        requests = api { c.api.joinRequests(k.id) }
        members = api { c.api.classMembers(k.id) }
    }

    fun addAssistant(email: String, onDone: () -> Unit) = act(onDone) {
        val k = klass ?: return@act
        api { c.api.addAssistant(k.id, EmailBody(email.trim().lowercase())) }
        members = api { c.api.classMembers(k.id) }
    }

    fun removeAssistant(userId: String) = withClass { k ->
        api { c.api.removeAssistant(k.id, userId) }
        members = api { c.api.classMembers(k.id) }
    }

    fun createCourse(code: String, title: String, onDone: () -> Unit) = act(onDone) {
        val k = klass ?: return@act
        api { c.api.createCourse(k.id, CourseBody(code = code.trim(), title = title.trim())) }
        courses = api { c.api.courses() }
    }

    private fun withClass(block: suspend (ClassDto) -> Unit) = act {
        klass?.let { block(it) }
    }
}

private const val STALE_AFTER_MILLIS = 30_000L
