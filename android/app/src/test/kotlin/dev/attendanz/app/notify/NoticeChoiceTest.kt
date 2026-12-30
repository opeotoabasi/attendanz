package dev.attendanz.app.notify

import org.junit.Assert.assertEquals
import org.junit.Test

class NoticeChoiceTest {
    @Test
    fun withoutGoogleNoticesAreOnUntilTheStudentSaysOtherwise() {
        assertEquals(NoticeChoice.ON, noticeChoice(null, viaGoogle = false))
        assertEquals(NoticeChoice.ON, noticeChoice("on", viaGoogle = false))
        assertEquals(NoticeChoice.OFF, noticeChoice("no", viaGoogle = false))
    }

    @Test
    fun withGoogleTheStudentIsAskedFirstBecauseGoogleWouldLearnThePhone() {
        assertEquals(NoticeChoice.NOT_ASKED, noticeChoice(null, viaGoogle = true))
        assertEquals(NoticeChoice.ON, noticeChoice("on", viaGoogle = true))
        assertEquals(NoticeChoice.OFF, noticeChoice("no", viaGoogle = true))
    }

    @Test
    fun anUnknownStoredValueIsTreatedAsNeverAsked() {
        assertEquals(NoticeChoice.ON, noticeChoice("maybe", viaGoogle = false))
        assertEquals(NoticeChoice.NOT_ASKED, noticeChoice("maybe", viaGoogle = true))
    }
}
