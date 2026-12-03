import pytest

from attendanz.crypto.der import CONTEXT, DerError, read_all, read_single
from tests.attest import boolean, explicit, integer, octets, seq


def test_reads_nested_values_and_high_tags() -> None:
    item = read_single(seq(integer(-2), octets(b"abc"), explicit(704, boolean(True))))
    a, b, c = item.children()
    assert a.as_int() == -2
    assert b.as_octets() == b"abc"
    assert (c.cls, c.tag) == (CONTEXT, 704)
    assert c.children()[0].as_bool() is True


def test_long_lengths() -> None:
    assert read_single(octets(bytes(300))).as_octets() == bytes(300)


def test_large_unsigned_integer() -> None:
    assert read_single(integer(0xFFFFFFFF)).as_int() == 0xFFFFFFFF


@pytest.mark.parametrize(
    "data",
    [
        b"\x04",  # no length
        b"\x04\x05abc",  # value runs past the end
        b"\x04\x80abc\x00\x00",  # indefinite length
        b"\x04\x85\x00\x00\x00\x00\x01a",  # 5-byte length
        b"\xbf\x81\x81\x81\x81\x01\x00",  # tag number too large
    ],
)
def test_refuses_malformed(data: bytes) -> None:
    with pytest.raises(DerError):
        read_all(data)


def test_single_needs_one_value() -> None:
    with pytest.raises(DerError):
        read_single(b"")


def test_refuses_trailing_bytes() -> None:
    with pytest.raises(DerError):
        read_single(octets(b"a") + b"\x00")


def test_type_checks() -> None:
    with pytest.raises(DerError):
        read_single(octets(b"a")).as_int()
    with pytest.raises(DerError):
        read_single(integer(1)).as_bool()
    with pytest.raises(DerError):
        read_single(integer(1)).children()
