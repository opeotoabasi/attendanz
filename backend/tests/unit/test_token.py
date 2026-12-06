import os
import uuid
from datetime import UTC, datetime, timedelta

import pytest

from attendanz.crypto.token import (
    TOKEN_BYTES,
    derive_token,
    is_fresh,
    token_matches,
    window_at,
    window_at_ms,
    window_in_session,
)

SECRET = bytes(range(32))
SID = uuid.UUID("0b6f2a1e-3c4d-4e5f-8a9b-0c1d2e3f4a5b")
NOW = datetime(2026, 12, 3, 9, 0, 7, tzinfo=UTC)  # 7 s into a window


def test_window_boundaries() -> None:
    assert window_at(datetime.fromtimestamp(0, UTC)) == 0
    assert window_at(datetime.fromtimestamp(14.999, UTC)) == 0
    assert window_at(datetime.fromtimestamp(15, UTC)) == 1
    assert window_at_ms(15_000) == 1
    assert window_at_ms(14_999) == 0


def test_window_needs_timezone() -> None:
    with pytest.raises(ValueError):
        window_at(datetime(2026, 1, 1))


def test_token_is_deterministic_and_10_bytes() -> None:
    w = window_at(NOW)
    t = derive_token(SECRET, SID, w)
    assert len(t) == TOKEN_BYTES
    assert t == derive_token(SECRET, SID, w)


def test_token_changes_every_window() -> None:
    w = window_at(NOW)
    assert derive_token(SECRET, SID, w) != derive_token(SECRET, SID, w + 1)


def test_token_depends_on_session_and_secret() -> None:
    w = window_at(NOW)
    assert derive_token(SECRET, SID, w) != derive_token(SECRET, uuid.uuid4(), w)
    assert derive_token(SECRET, SID, w) != derive_token(os.urandom(32), SID, w)


@pytest.mark.parametrize("offset", [-1, 0, 1])
def test_fresh_within_one_window(offset: int) -> None:
    assert is_fresh(window_at(NOW) + offset, NOW)


@pytest.mark.parametrize("offset", [-3, -2, 2, 3])
def test_not_fresh_beyond_one_window(offset: int) -> None:
    assert not is_fresh(window_at(NOW) + offset, NOW)


def test_token_matches_only_its_own_window() -> None:
    w = window_at(NOW)
    t = derive_token(SECRET, SID, w)
    assert token_matches(SECRET, SID, w, t)
    assert not token_matches(SECRET, SID, w + 1, t)
    assert not token_matches(SECRET, SID, w - 1, t)


def test_wrong_secret_does_not_match() -> None:
    w = window_at(NOW)
    assert not token_matches(os.urandom(32), SID, w, derive_token(SECRET, SID, w))


def test_bad_inputs_never_match() -> None:
    w = window_at(NOW)
    t = derive_token(SECRET, SID, w)
    assert not token_matches(SECRET, SID, w, t[:-1])
    assert not token_matches(SECRET, SID, w, t + b"\x00")
    assert not token_matches(SECRET, SID, -1, t)


def test_secret_must_be_32_bytes() -> None:
    with pytest.raises(ValueError):
        derive_token(b"short", SID, 1)


def test_window_in_session() -> None:
    start = NOW
    end = NOW + timedelta(hours=1)
    ws, we = window_at(start), window_at(end)
    assert window_in_session(ws, start, end)
    assert window_in_session(ws - 1, start, end)  # one window of slack before start
    assert not window_in_session(ws - 2, start, end)
    assert window_in_session(we + 1, start, end)  # one window of slack after end
    assert not window_in_session(we + 2, start, end)


# --- one token per signal (token-spec v3) -------------------------------------------------


def test_signal_tokens_are_independent() -> None:
    w = window_at(NOW)
    ble = derive_token(SECRET, SID, w, "ble")
    audio = derive_token(SECRET, SID, w, "audio")
    qr = derive_token(SECRET, SID, w, "qr")
    assert (len(ble), len(audio), len(qr)) == (10, 6, 10)
    assert ble == derive_token(SECRET, SID, w)  # Bluetooth unchanged from v2
    assert audio != ble[:6] and qr != ble


def test_signal_token_only_matches_its_own_signal() -> None:
    w = window_at(NOW)
    qr = derive_token(SECRET, SID, w, "qr")
    assert token_matches(SECRET, SID, w, qr, "qr")
    assert not token_matches(SECRET, SID, w, qr, "ble")
    assert not token_matches(SECRET, SID, w, qr[:6], "audio")
    assert not token_matches(SECRET, SID, w, qr, "gps")


def test_unknown_signal_has_no_token() -> None:
    with pytest.raises(ValueError):
        derive_token(SECRET, SID, 1, "gps")
