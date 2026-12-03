"""Bluetooth advert payload, v2 (docs/token-spec.md, section 3).

    version (1) = 0x02 | short_id (4) | window low 16 bits (2) | token (10)   -> 17 bytes

The server never receives adverts; this module exists so the spec has one executable
definition here, matching the Android code, and so the shared test vectors are generated
from it.
"""

from dataclasses import dataclass

from attendanz.crypto.token import TOKEN_BYTES

ADVERT_VERSION = 0x02
ADVERT_BYTES = 1 + 4 + 2 + TOKEN_BYTES
WINDOW_LOW_MODULUS = 1 << 16


@dataclass(frozen=True)
class Advert:
    short_id: int
    window_low: int
    token: bytes


def encode_advert(short_id: int, window: int, token: bytes) -> bytes:
    if not 0 <= short_id < 2**32:
        raise ValueError("short_id must fit in 32 bits")
    if len(token) != TOKEN_BYTES:
        raise ValueError("token must be 10 bytes")
    if window < 0:
        raise ValueError("window must be non-negative")
    return (
        bytes([ADVERT_VERSION])
        + short_id.to_bytes(4, "big")
        + (window % WINDOW_LOW_MODULUS).to_bytes(2, "big")
        + token
    )


def decode_advert(payload: bytes) -> Advert:
    if len(payload) != ADVERT_BYTES or payload[0] != ADVERT_VERSION:
        raise ValueError("not an Attendanz v2 advert")
    return Advert(
        short_id=int.from_bytes(payload[1:5], "big"),
        window_low=int.from_bytes(payload[5:7], "big"),
        token=payload[7:],
    )


def recover_window(window_low: int, estimate: int) -> int:
    """The full window whose low 16 bits are `window_low`, nearest to `estimate`.

    `estimate` is the window by the listening phone's own clock. The result is right as
    long as that clock is within about 5.6 days (32768 windows) of the true time.
    """
    if not 0 <= window_low < WINDOW_LOW_MODULUS:
        raise ValueError("window_low must fit in 16 bits")
    base = estimate - (estimate % WINDOW_LOW_MODULUS) + window_low
    best = min(
        (base - WINDOW_LOW_MODULUS, base, base + WINDOW_LOW_MODULUS),
        key=lambda w: (abs(w - estimate), w),
    )
    return max(best, window_low)
