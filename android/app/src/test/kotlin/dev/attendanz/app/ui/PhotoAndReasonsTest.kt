package dev.attendanz.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PhotoAndReasonsTest {
    @Test
    fun bigPhotosShrinkAndSmallOnesAreLeftAlone() {
        assertEquals(480 to 640, fittedSize(960, 1280))
        assertEquals(640 to 480, fittedSize(4000, 3000))
        assertEquals(300 to 400, fittedSize(300, 400))
        assertEquals(1 to 640, fittedSize(2, 5000))
    }

    @Test
    fun everyReasonTheServerGivesHasWords() {
        // backend/src/attendanz/scoring.py, Flag
        val flags = listOf(
            "stale_token", "token_mismatch", "window_outside_session", "window_in_future", "client_time_mismatch",
            "no_room_signal", "missing_required_signal", "lecture_cancelled", "device_not_bound_to_user",
            "device_revoked", "device_pending_reverification", "class_rep_self_checkin", "selfie_missing",
            "selfie_to_review", "device_attestation_missing", "device_attestation_invalid",
            "device_key_not_biometric", "device_integrity_doubtful", "started_the_session",
        )
        flags.forEach { assertNotEquals("no words for $it", it, reasonWords(it)) }
        assertEquals("something_new", reasonWords("something_new"))
    }

    @Test
    fun sessionTimesAreShownInLagos() {
        assertEquals("Thu 3 Dec 10:00", dateTimeLabel("2026-12-03T09:00:00Z"))
        assertEquals("2026-12-04", lagosDate("2026-12-03T23:30:00Z"))
    }

    @Test
    fun theResultSentenceDoesNotRepeatItsTitle() {
        assertEquals("You are marked present. Your class rep can see it now.", outcomeBody("Checked in."))
        assertEquals("A person will review this check-in.", outcomeBody("Recorded. A person will review this check-in."))
        assertEquals("You have already checked in to this session.", outcomeBody("Not recorded: you have already checked in to this session."))
        assertEquals("Saved on this phone.", outcomeBody("Saved on this phone."))
    }
}
