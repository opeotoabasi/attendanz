"""A minimal, strict DER reader: just enough to read Android's key attestation extension.

Reads tag-length-value items with bounds checks. Refuses indefinite lengths, oversized
lengths and trailing bytes. Does not interpret anything; callers do.
"""

from dataclasses import dataclass

UNIVERSAL, APPLICATION, CONTEXT, PRIVATE = 0, 1, 2, 3

BOOLEAN = 1
INTEGER = 2
OCTET_STRING = 4
NULL = 5
ENUMERATED = 10
SEQUENCE = 16
SET = 17


class DerError(ValueError):
    pass


@dataclass(frozen=True)
class Tlv:
    cls: int
    constructed: bool
    tag: int
    value: bytes

    def is_universal(self, tag: int) -> bool:
        return self.cls == UNIVERSAL and self.tag == tag

    def children(self) -> list["Tlv"]:
        if not self.constructed:
            raise DerError("not a constructed value")
        return read_all(self.value)

    def as_int(self) -> int:
        if not (self.is_universal(INTEGER) or self.is_universal(ENUMERATED)):
            raise DerError("expected INTEGER or ENUMERATED")
        if not self.value or len(self.value) > 16:
            raise DerError("bad integer length")
        return int.from_bytes(self.value, "big", signed=True)

    def as_bool(self) -> bool:
        if not self.is_universal(BOOLEAN) or len(self.value) != 1:
            raise DerError("expected BOOLEAN")
        return self.value != b"\x00"

    def as_octets(self) -> bytes:
        if not self.is_universal(OCTET_STRING):
            raise DerError("expected OCTET STRING")
        return self.value


def read_one(data: bytes, pos: int = 0) -> tuple[Tlv, int]:
    """Read one item at `pos`; return it and the position after it."""
    end = len(data)
    if pos >= end:
        raise DerError("truncated: no tag")
    first = data[pos]
    pos += 1
    cls, constructed, tag = first >> 6, bool(first & 0x20), first & 0x1F
    if tag == 0x1F:  # high tag number form
        tag = 0
        for _ in range(4):
            if pos >= end:
                raise DerError("truncated tag")
            b = data[pos]
            pos += 1
            tag = (tag << 7) | (b & 0x7F)
            if not b & 0x80:
                break
        else:
            raise DerError("tag number too large")
    if pos >= end:
        raise DerError("truncated: no length")
    b = data[pos]
    pos += 1
    if b < 0x80:
        length = b
    elif b == 0x80:
        raise DerError("indefinite length is not DER")
    else:
        n = b & 0x7F
        if n > 4 or pos + n > end:
            raise DerError("bad length")
        length = int.from_bytes(data[pos : pos + n], "big")
        pos += n
    if pos + length > end:
        raise DerError("value runs past the end")
    return Tlv(cls, constructed, tag, data[pos : pos + length]), pos + length


def read_all(data: bytes) -> list[Tlv]:
    """Read consecutive items that must exactly fill `data`."""
    items: list[Tlv] = []
    pos = 0
    while pos < len(data):
        item, pos = read_one(data, pos)
        items.append(item)
    return items


def read_single(data: bytes) -> Tlv:
    """Read exactly one item filling `data`."""
    item, pos = read_one(data)
    if pos != len(data):
        raise DerError("trailing bytes")
    return item
