package dev.attendanz.app.ui

/** Why a check-in went to review, in words for the class rep (server: scoring.Flag). */
fun reasonWords(flag: String): String = when (flag) {
    "stale_token" -> "The room code was already old"
    "token_mismatch" -> "A room code was wrong"
    "window_outside_session" -> "Heard outside the session's time"
    "window_in_future" -> "The phone's time is ahead"
    "client_time_mismatch" -> "The phone's clock disagrees with the room code"
    "no_room_signal" -> "No room signal could be confirmed"
    "missing_required_signal" -> "A test needs Bluetooth and sound; one is missing"
    "lecture_cancelled" -> "The lecture had been cancelled"
    "device_not_bound_to_user" -> "Sent from someone else's phone"
    "device_revoked" -> "Sent from a phone they have replaced"
    "device_pending_reverification" -> "A new phone, not yet confirmed"
    "class_rep_self_checkin" -> "A rep's or assistant's own check-in"
    "started_the_session" -> "Started the class"
    "marked_by_hand" -> "Marked by hand"
    "selfie_missing" -> "No selfie was sent"
    "selfie_to_review" -> "Selfie to check"
    "device_attestation_missing", "device_attestation_invalid" -> "The phone could not prove its key is in secure hardware"
    "device_key_not_biometric" -> "This phone has no trusted fingerprint sensor"
    "device_integrity_doubtful" -> "The phone's system software is modified"
    else -> flag
}

/** Register states in words (server: register.State). */
fun stateWords(state: String): String = when (state) {
    "present" -> "Present"
    "to_review" -> "To be reviewed"
    "not_accepted" -> "Not accepted"
    "absent" -> "Absent"
    else -> state
}
