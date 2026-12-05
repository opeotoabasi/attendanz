package dev.attendanz.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.attendanz.app.AppContainer
import dev.attendanz.app.net.CourseBody
import dev.attendanz.app.net.CourseDto
import dev.attendanz.app.net.CourseStudentDto
import dev.attendanz.app.net.ExtraLectureBody
import dev.attendanz.app.net.LectureDto
import dev.attendanz.app.net.SlotBody
import dev.attendanz.app.net.SlotDto
import dev.attendanz.app.net.StudentEmail
import dev.attendanz.app.net.StudentsBody
import dev.attendanz.app.net.api

/** One course, for its rep and assistants: timetable, lectures, students (ADR 0013, 0014). */
class CourseViewModel(private val c: AppContainer, val courseId: String) : ActionViewModel() {
    var course by mutableStateOf<CourseDto?>(null)
        private set
    var slots by mutableStateOf<List<SlotDto>>(emptyList())
        private set
    var lectures by mutableStateOf<List<LectureDto>>(emptyList())
        private set
    var students by mutableStateOf<List<CourseStudentDto>?>(null)
        private set

    init {
        refresh()
    }

    fun refresh() = act {
        course = api { c.api.courses() }.firstOrNull { it.id == courseId }
        slots = api { c.api.slots(courseId) }
        loadLectures()
        students = api { c.api.courseStudents(courseId) }
    }

    private suspend fun loadLectures() {
        lectures = api { c.api.lectures(days = 31) }.filter { it.courseId == courseId }
    }

    fun rename(code: String, title: String, onDone: () -> Unit) = act(onDone) {
        course = api { c.api.updateCourse(courseId, CourseBody(code = code.trim(), title = title.trim())) }
    }

    fun saveSlot(existing: SlotDto?, body: SlotBody, onDone: () -> Unit) = act(onDone) {
        if (existing == null) api { c.api.addSlot(courseId, body) } else api { c.api.updateSlot(existing.id, body) }
        slots = api { c.api.slots(courseId) }
        loadLectures()
    }

    fun deleteSlot(slot: SlotDto) = act {
        api { c.api.deleteSlot(slot.id) }
        slots = api { c.api.slots(courseId) }
        loadLectures()
    }

    fun addExtra(body: ExtraLectureBody, onDone: () -> Unit) = act(onDone) {
        api { c.api.addExtraLecture(courseId, body) }
        loadLectures()
    }

    fun setCancelled(lecture: LectureDto, cancelled: Boolean) = act {
        if (cancelled) api { c.api.cancelLecture(lecture.id) } else api { c.api.restoreLecture(lecture.id) }
        loadLectures()
    }

    /** Carry-overs from other classes, or class members taken back. */
    fun addStudents(emails: List<String>, onDone: () -> Unit) = act(onDone) {
        val r = api { c.api.addCourseStudents(courseId, StudentsBody(emails.map { StudentEmail(it.trim().lowercase()) })) }
        students = api { c.api.courseStudents(courseId) }
        message = buildString {
            append("Added ${r.added}.")
            if (r.alreadyTaking > 0) append(" ${r.alreadyTaking} already taking it.")
            if (r.invalidEmails.isNotEmpty()) append(" Not student emails: ${r.invalidEmails.joinToString()}.")
        }
    }

    fun removeStudent(student: CourseStudentDto) = act {
        api { c.api.removeCourseStudent(courseId, student.userId) }
        students = api { c.api.courseStudents(courseId) }
    }
}
