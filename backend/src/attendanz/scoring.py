"""Confidence scoring and the tiers' signal rules (ADR 0015).

Rule from CLAUDE.md: never hard-reject on a machine score. A low score or any flag sends
the check-in to human review; it is never discarded.
"""

from collections.abc import Collection
from dataclasses import dataclass

from attendanz.models import CheckinStatus, Tier

ACCEPT_THRESHOLD = 70
STRONG_SIGNALS = frozenset({"ble", "audio"})  # hard to carry out of the room
TEST_SIGNALS = frozenset({"ble", "audio"})  # a Test session needs both (ADR 0015)
# Reasons for review that say nothing bad about the check-in, so they cost no points.
NO_PENALTY = frozenset({"selfie_to_review"})
# Weak points of a phone that an Open session does not care about (ADR 0024).
OPEN_IGNORES = frozenset({"device_key_not_biometric", "device_attestation_missing"})


class Flag:
    """Reasons a stored check-in needs a human to look at it."""

    STALE_TOKEN = "stale_token"  # noqa: S105 (flag name, not a secret)
    TOKEN_MISMATCH = "token_mismatch"  # noqa: S105 (flag name, not a secret)
    WINDOW_OUTSIDE_SESSION = "window_outside_session"
    WINDOW_IN_FUTURE = "window_in_future"
    CLIENT_TIME_MISMATCH = "client_time_mismatch"
    NO_ROOM_SIGNAL = "no_room_signal"  # no proof passed
    MISSING_REQUIRED_SIGNAL = "missing_required_signal"  # the tier needs another signal
    LECTURE_CANCELLED = "lecture_cancelled"  # a phone started a lecture the server cancelled
    DEVICE_NOT_BOUND_TO_USER = "device_not_bound_to_user"
    DEVICE_REVOKED = "device_revoked"
    DEVICE_PENDING_REVERIFICATION = "device_pending_reverification"
    CLASS_REP_SELF_CHECKIN = "class_rep_self_checkin"
    STARTED_THE_SESSION = "started_the_session"  # present for that, not a reason to review
    MARKED_BY_HAND = "marked_by_hand"  # a rep or assistant vouched for them (ADR 0025)
    SELFIE_MISSING = "selfie_missing"  # one was needed (ADR 0020)
    SELFIE_TO_REVIEW = "selfie_to_review"  # one was sent: a person has to look at it
    # Copied from the device (attestation.TrustFlag), set at binding:
    DEVICE_ATTESTATION_MISSING = "device_attestation_missing"
    DEVICE_ATTESTATION_INVALID = "device_attestation_invalid"
    DEVICE_KEY_NOT_BIOMETRIC = "device_key_not_biometric"
    DEVICE_INTEGRITY_DOUBTFUL = "device_integrity_doubtful"


def tier_flags(tier: Tier, proven: Collection[str]) -> list[str]:
    """What the session's tier says about the proven room signals."""
    if not proven:
        return [Flag.NO_ROOM_SIGNAL]
    if tier is Tier.TEST and not set(proven) >= TEST_SIGNALS:
        return [Flag.MISSING_REQUIRED_SIGNAL]
    return []


@dataclass(frozen=True)
class ScoreInput:
    proven: Collection[str]  # room signals whose proofs passed every check
    offline: bool
    flags: Collection[str]


def score(inp: ScoreInput) -> int:
    if STRONG_SIGNALS & set(inp.proven):
        value = 100
    elif "qr" in inp.proven:
        value = 60  # a photo of the code can be forwarded: QR alone goes to review
    else:
        value = 0
    if inp.offline:
        value -= 20
    value -= 40 * len(set(inp.flags) - NO_PENALTY)
    return max(0, min(100, value))


def decide(inp: ScoreInput) -> tuple[int, CheckinStatus]:
    s = score(inp)
    if inp.flags or s < ACCEPT_THRESHOLD:
        return s, CheckinStatus.PENDING_REVIEW
    return s, CheckinStatus.ACCEPTED
