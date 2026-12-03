"""Fake Android key attestation for tests: a test root CA and leaf certificates carrying a
key description extension, built like a phone's Keystore would (docs: ADR 0011).

Only the server's parsing and policy are tested this way. Real chains from real phones are
the proof; see docs/manual-tests/.
"""

import base64
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.x509.oid import NameOID

from attendanz.attestation import KEY_DESCRIPTION_OID

# --- a tiny DER writer (the mirror of attendanz.crypto.der) ---------------------------------


def tlv(first_byte: int, value: bytes, tag: int | None = None) -> bytes:
    """`first_byte` holds class and constructed bits; `tag` >= 31 uses the long form."""
    if tag is not None and tag >= 31:
        digits = []
        t = tag
        while True:
            digits.append(t & 0x7F)
            t >>= 7
            if not t:
                break
        digits.reverse()
        head = bytes([first_byte | 0x1F]) + bytes([d | 0x80 for d in digits[:-1]] + [digits[-1]])
    else:
        head = bytes([first_byte | (tag or 0)])
    n = len(value)
    if n < 0x80:
        length = bytes([n])
    else:
        raw = n.to_bytes((n.bit_length() + 7) // 8, "big")
        length = bytes([0x80 | len(raw)]) + raw
    return head + length + value


def integer(v: int, tag: int = 0x02) -> bytes:
    raw = v.to_bytes(max(1, (v.bit_length() + 8) // 8), "big", signed=True)
    return tlv(tag, raw)


def enumerated(v: int) -> bytes:
    return integer(v, 0x0A)


def octets(b: bytes) -> bytes:
    return tlv(0x04, b)


def boolean(v: bool) -> bytes:
    return tlv(0x01, b"\xff" if v else b"\x00")


def null() -> bytes:
    return tlv(0x05, b"")


def seq(*items: bytes) -> bytes:
    return tlv(0x30, b"".join(items))


def set_of(*items: bytes) -> bytes:
    return tlv(0x31, b"".join(items))


def explicit(tag: int, inner: bytes) -> bytes:
    return tlv(0xA0, inner, tag=tag)


# --- key description ----------------------------------------------------------------------


@dataclass
class KeyProps:
    """What the phone's hardware says about the key. Defaults: what our app asks for."""

    security_level: int = 1  # 0 software, 1 TEE, 2 StrongBox
    challenge: bytes = b""
    no_auth_required: bool = False
    user_auth_type: int | None = 2  # fingerprint / strong biometric only
    auth_timeout: int | None = None
    device_locked: bool = True
    boot_state: int = 0  # verified
    with_root_of_trust: bool = True
    algorithm: int = 3  # EC
    curve: int = 1  # P-256
    purposes: tuple[int, ...] = (2,)  # sign


def key_description(p: KeyProps) -> bytes:
    hw = [
        explicit(1, set_of(*(integer(x) for x in p.purposes))),
        explicit(2, integer(p.algorithm)),
        explicit(10, integer(p.curve)),
    ]
    if p.no_auth_required:
        hw.append(explicit(503, null()))
    if p.user_auth_type is not None:
        hw.append(explicit(504, integer(p.user_auth_type)))
    if p.auth_timeout is not None:
        hw.append(explicit(505, integer(p.auth_timeout)))
    if p.with_root_of_trust:
        hw.append(
            explicit(
                704,
                seq(
                    octets(bytes(32)),
                    boolean(p.device_locked),
                    enumerated(p.boot_state),
                    octets(bytes(32)),
                ),
            )
        )
    return seq(
        integer(200),  # attestation version (KeyMint 2)
        enumerated(p.security_level),
        integer(200),
        enumerated(p.security_level),
        octets(p.challenge),
        octets(b""),
        seq(explicit(701, integer(1_764_000_000_000))),  # software-enforced: creation time
        seq(*hw),
    )


# --- certificates -------------------------------------------------------------------------

_NOW = datetime(2026, 1, 1, tzinfo=UTC)


def _name(cn: str) -> x509.Name:
    return x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, cn)])


def _cert(
    subject: str,
    public_key: ec.EllipticCurvePublicKey,
    issuer: str,
    issuer_key: ec.EllipticCurvePrivateKey,
    *,
    ca: bool,
    extension: bytes | None = None,
    not_after: datetime | None = None,
) -> x509.Certificate:
    b = (
        x509.CertificateBuilder()
        .subject_name(_name(subject))
        .issuer_name(_name(issuer))
        .public_key(public_key)
        .serial_number(x509.random_serial_number())
        .not_valid_before(_NOW - timedelta(days=365))
        .not_valid_after(not_after or _NOW + timedelta(days=3650))
        .add_extension(x509.BasicConstraints(ca=ca, path_length=None), critical=True)
    )
    if extension is not None:
        b = b.add_extension(x509.UnrecognizedExtension(KEY_DESCRIPTION_OID, extension), False)
    return b.sign(issuer_key, hashes.SHA256())


def _b64(cert: x509.Certificate) -> str:
    return base64.b64encode(cert.public_bytes(serialization.Encoding.DER)).decode("ascii")


class TestAttestationCA:
    """Stands in for Google's root and a phone maker's intermediate."""

    __test__ = False  # not a pytest test class

    def __init__(self) -> None:
        self.root_key = ec.generate_private_key(ec.SECP256R1())
        self.root = _cert(
            "Test Root", self.root_key.public_key(), "Test Root", self.root_key, ca=True
        )
        self.inter_key = ec.generate_private_key(ec.SECP256R1())
        self.inter = _cert(
            "Test Intermediate", self.inter_key.public_key(), "Test Root", self.root_key, ca=True
        )

    @property
    def roots(self) -> frozenset[bytes]:
        return frozenset(
            {
                self.root_key.public_key().public_bytes(
                    serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo
                )
            }
        )

    def chain(self, key: ec.EllipticCurvePublicKey, props: KeyProps) -> list[str]:
        """Leaf first, as the Keystore returns it."""
        leaf = _cert(
            "Android Keystore Key",
            key,
            "Test Intermediate",
            self.inter_key,
            ca=False,
            extension=key_description(props),
        )
        return [_b64(leaf), _b64(self.inter), _b64(self.root)]

    def expired_intermediate_chain(
        self, key: ec.EllipticCurvePublicKey, props: KeyProps
    ) -> list[str]:
        inter = _cert(
            "Test Intermediate",
            self.inter_key.public_key(),
            "Test Root",
            self.root_key,
            ca=True,
            not_after=_NOW - timedelta(days=1),
        )
        leaf = _cert(
            "Android Keystore Key",
            key,
            "Test Intermediate",
            self.inter_key,
            ca=False,
            extension=key_description(props),
        )
        return [_b64(leaf), _b64(inter), _b64(self.root)]


TEST_CA = TestAttestationCA()
