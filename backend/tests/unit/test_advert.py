import pytest

from attendanz.crypto.advert import ADVERT_BYTES, decode_advert, encode_advert, recover_window

TOKEN = bytes(range(10))


def test_round_trip() -> None:
    payload = encode_advert(0xDEADBEEF, 70_000, TOKEN)
    assert len(payload) == ADVERT_BYTES == 17
    a = decode_advert(payload)
    assert (a.short_id, a.window_low, a.token) == (0xDEADBEEF, 70_000 - 65_536, TOKEN)


@pytest.mark.parametrize(
    "payload",
    [b"", bytes(17), b"\x01" + bytes(14), b"\x02" + bytes(15), b"\x02" + bytes(17)],
)
def test_decode_refuses_other_formats(payload: bytes) -> None:
    with pytest.raises(ValueError):
        decode_advert(payload)


@pytest.mark.parametrize(
    ("short_id", "window", "token"),
    [(-1, 1, TOKEN), (2**32, 1, TOKEN), (1, -1, TOKEN), (1, 1, bytes(9))],
)
def test_encode_refuses_bad_input(short_id: int, window: int, token: bytes) -> None:
    with pytest.raises(ValueError):
        encode_advert(short_id, window, token)


@pytest.mark.parametrize("offset", [-32_767, -1_000, -1, 0, 1, 1_000, 32_767])
def test_recovery_within_half_range(offset: int) -> None:
    true_window = 117_650_160
    assert recover_window(true_window % 65_536, true_window + offset) == true_window


def test_recovery_refuses_bad_low_bits() -> None:
    with pytest.raises(ValueError):
        recover_window(65_536, 10)
