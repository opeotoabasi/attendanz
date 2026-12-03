"""Android key attestation: what the phone's hardware says about the check-in key (ADR 0011).

At binding, the app creates its signing key with a server-issued challenge. The Keystore
returns a certificate chain whose leaf holds the key and a "key description" extension,
signed up to a Google root. From it the server learns, without trusting the app:

- the key lives in secure hardware (TEE or StrongBox), not software;
- it needs a strong biometric for every use, and nothing else (no PIN or pattern);
- the phone's bootloader is locked and its software verified.

Nothing here rejects a phone. Each problem becomes a device trust flag that sends the
phone's check-ins to review (CLAUDE.md: never hard-reject on a machine score).

Not done yet: Google's attestation revocation list (Phase 5) and checking the attesting
app's package and signing certificate (with Play Integrity, Phase 5).
"""

import base64
import hashlib
import hmac
import itertools
import logging
import os
import uuid
from collections.abc import Callable, Iterable, Sequence
from dataclasses import dataclass, field
from datetime import datetime
from enum import StrEnum
from pathlib import Path

from cryptography import x509
from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import serialization

from attendanz.crypto.der import CONTEXT, DerError, Tlv, read_single

log = logging.getLogger(__name__)

KEY_DESCRIPTION_OID = x509.ObjectIdentifier("1.3.6.1.4.1.11129.2.1.17")
MAX_CHAIN = 10

# AuthorizationList tags (Keymaster/KeyMint).
TAG_PURPOSE = 1
TAG_ALGORITHM = 2
TAG_EC_CURVE = 10
TAG_NO_AUTH_REQUIRED = 503
TAG_USER_AUTH_TYPE = 504
TAG_AUTH_TIMEOUT = 505
TAG_ROOT_OF_TRUST = 704

PURPOSE_SIGN = 2
ALGORITHM_EC = 3
CURVE_P256 = 1
AUTH_PASSWORD = 1
AUTH_FINGERPRINT = 2  # any Class 3 biometric
BOOT_VERIFIED = 0

CHALLENGE_TTL_SECONDS = 600
_CHALLENGE_VERSION = 1
_CHALLENGE_LABEL = b"attendanz-device-challenge-v1"


class TrustFlag:
    """Device trust flags. Stored on the device; copied onto each of its check-ins."""

    ATTESTATION_MISSING = "device_attestation_missing"
    ATTESTATION_INVALID = "device_attestation_invalid"
    KEY_NOT_BIOMETRIC = "device_key_not_biometric"
    INTEGRITY_DOUBTFUL = "device_integrity_doubtful"


class SecurityLevel(StrEnum):
    SOFTWARE = "software"
    TEE = "tee"
    STRONGBOX = "strongbox"


_LEVELS = {0: SecurityLevel.SOFTWARE, 1: SecurityLevel.TEE, 2: SecurityLevel.STRONGBOX}


@dataclass(frozen=True)
class RootOfTrust:
    device_locked: bool
    verified_boot_state: int


@dataclass(frozen=True)
class AuthorizationList:
    purposes: frozenset[int] = frozenset()
    algorithm: int | None = None
    ec_curve: int | None = None
    no_auth_required: bool = False
    user_auth_type: int | None = None
    auth_timeout: int | None = None
    root_of_trust: RootOfTrust | None = None


@dataclass(frozen=True)
class KeyDescription:
    attestation_version: int
    security_level: SecurityLevel
    challenge: bytes
    software_enforced: AuthorizationList
    hardware_enforced: AuthorizationList


@dataclass
class AttestationResult:
    flags: list[str] = field(default_factory=list)
    security_level: SecurityLevel | None = None
    reason: str | None = None  # why it is invalid; for logs, never shown to students


class AttestationError(ValueError):
    pass


# --- parsing ---------------------------------------------------------------------------------


def _explicit(item: Tlv) -> Tlv:
    inner = item.children()
    if len(inner) != 1:
        raise DerError("explicit tag must wrap exactly one value")
    return inner[0]


def parse_authorization_list(item: Tlv) -> AuthorizationList:
    values: dict[int, Tlv] = {}
    for entry in item.children():
        if entry.cls != CONTEXT or not entry.constructed:
            raise DerError("authorization list entries are explicit context tags")
        if entry.tag in values:
            raise DerError(f"tag {entry.tag} repeated")
        values[entry.tag] = _explicit(entry)

    def int_or_none(tag: int) -> int | None:
        return values[tag].as_int() if tag in values else None

    rot = None
    if TAG_ROOT_OF_TRUST in values:
        parts = values[TAG_ROOT_OF_TRUST].children()
        if len(parts) < 3:
            raise DerError("root of trust too short")
        rot = RootOfTrust(device_locked=parts[1].as_bool(), verified_boot_state=parts[2].as_int())
    purposes: frozenset[int] = frozenset()
    if TAG_PURPOSE in values:
        purposes = frozenset(p.as_int() for p in values[TAG_PURPOSE].children())
    return AuthorizationList(
        purposes=purposes,
        algorithm=int_or_none(TAG_ALGORITHM),
        ec_curve=int_or_none(TAG_EC_CURVE),
        no_auth_required=TAG_NO_AUTH_REQUIRED in values,
        user_auth_type=int_or_none(TAG_USER_AUTH_TYPE),
        auth_timeout=int_or_none(TAG_AUTH_TIMEOUT),
        root_of_trust=rot,
    )


def parse_key_description(ext_value: bytes) -> KeyDescription:
    try:
        fields = read_single(ext_value).children()
        if len(fields) < 8:
            raise DerError("key description too short")
        level = fields[1].as_int()
        if level not in _LEVELS:
            raise DerError("unknown security level")
        return KeyDescription(
            attestation_version=fields[0].as_int(),
            security_level=_LEVELS[level],
            challenge=fields[4].as_octets(),
            software_enforced=parse_authorization_list(fields[6]),
            hardware_enforced=parse_authorization_list(fields[7]),
        )
    except DerError as exc:
        raise AttestationError(f"unreadable key description: {exc}") from exc


# --- trusted roots ---------------------------------------------------------------------------

_ROOTS_FILE = Path(__file__).with_name("attestation_roots.pem")


def _spki(cert: x509.Certificate) -> bytes:
    return cert.public_key().public_bytes(
        serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo
    )


def load_roots_pem(pem: bytes) -> frozenset[bytes]:
    """Public keys (SPKI DER) of the root certificates in `pem`."""
    return frozenset(_spki(c) for c in x509.load_pem_x509_certificates(pem))


def google_roots() -> frozenset[bytes]:
    """Google's attestation root keys, from https://android.googleapis.com/attestation/root.

    Roots are trusted by key, not by certificate: Google has re-issued a root certificate
    with the same key, and phones may still send the older one.
    """
    return load_roots_pem(_ROOTS_FILE.read_bytes())


# --- challenge -------------------------------------------------------------------------------


def _challenge_mac(key: bytes, body: bytes) -> bytes:
    return hmac.new(key, _CHALLENGE_LABEL + body, hashlib.sha256).digest()[:16]


def issue_challenge(key: bytes, user_id: uuid.UUID, now: datetime) -> tuple[bytes, int]:
    """A stateless, user-bound challenge valid for 10 minutes: version | user | expiry |
    random | MAC. Returns it and its expiry (Unix seconds)."""
    expires = int(now.timestamp()) + CHALLENGE_TTL_SECONDS
    body = bytes([_CHALLENGE_VERSION]) + user_id.bytes + expires.to_bytes(8, "big") + os.urandom(16)
    return body + _challenge_mac(key, body), expires


def challenge_valid(key: bytes, challenge: bytes, user_id: uuid.UUID, now: datetime) -> bool:
    if len(challenge) != 57 or challenge[0] != _CHALLENGE_VERSION:
        return False
    body, mac = challenge[:41], challenge[41:]
    if not hmac.compare_digest(_challenge_mac(key, body), mac):
        return False
    expires = int.from_bytes(body[17:25], "big")
    return body[1:17] == user_id.bytes and now.timestamp() <= expires


# --- verification ----------------------------------------------------------------------------


def _decode_chain(chain_b64: Sequence[str]) -> list[x509.Certificate]:
    if not 2 <= len(chain_b64) <= MAX_CHAIN:
        raise AttestationError("chain must have 2 to 10 certificates")
    try:
        return [
            x509.load_der_x509_certificate(base64.b64decode(c, validate=True)) for c in chain_b64
        ]
    except ValueError as exc:
        raise AttestationError(f"unreadable certificate: {exc}") from exc


def _check_chain(chain: list[x509.Certificate], roots: Iterable[bytes], now: datetime) -> None:
    for child, parent in itertools.pairwise(chain):
        try:
            child.verify_directly_issued_by(parent)
        except (ValueError, TypeError, InvalidSignature) as exc:
            raise AttestationError("chain signature does not verify") from exc
    if _spki(chain[-1]) not in set(roots):
        raise AttestationError("chain does not end at a trusted root")
    # Intermediates must be in date. The leaf's dates are set by the phone and are not
    # meaningful; the root is trusted by key.
    for cert in chain[1:-1]:
        if not cert.not_valid_before_utc <= now <= cert.not_valid_after_utc:
            raise AttestationError("intermediate certificate out of date")
    for cert in chain[1:]:
        try:
            cert.extensions.get_extension_for_oid(KEY_DESCRIPTION_OID)
        except x509.ExtensionNotFound:
            continue
        raise AttestationError("key description found above the leaf")


def verify_attestation(
    chain_b64: Sequence[str] | None,
    public_key_spki: bytes,
    *,
    roots: Iterable[bytes],
    now: datetime,
    challenge_ok: Callable[[bytes], bool],
) -> AttestationResult:
    """Judge a binding's attestation. Never raises for bad input: returns flags."""
    if not chain_b64:
        return AttestationResult(flags=[TrustFlag.ATTESTATION_MISSING], reason="no attestation")
    try:
        chain = _decode_chain(chain_b64)
        leaf = chain[0]
        if _spki(leaf) != public_key_spki:
            raise AttestationError("leaf key is not the key being bound")
        _check_chain(chain, roots, now)
        try:
            ext = leaf.extensions.get_extension_for_oid(KEY_DESCRIPTION_OID).value
        except x509.ExtensionNotFound as exc:
            raise AttestationError("leaf has no key description") from exc
        if not isinstance(ext, x509.UnrecognizedExtension):
            raise AttestationError("unexpected key description type")
        kd = parse_key_description(ext.value)
        if kd.security_level is SecurityLevel.SOFTWARE:
            return AttestationResult(
                flags=[TrustFlag.ATTESTATION_INVALID],
                security_level=kd.security_level,
                reason="key is not in secure hardware",
            )
        if not challenge_ok(kd.challenge):
            raise AttestationError("challenge is wrong or expired")
        hw = kd.hardware_enforced
        if hw.algorithm != ALGORITHM_EC or hw.ec_curve != CURVE_P256:
            raise AttestationError("hardware key is not EC P-256")
        if PURPOSE_SIGN not in hw.purposes:
            raise AttestationError("hardware key cannot sign")
    except AttestationError as exc:
        return AttestationResult(flags=[TrustFlag.ATTESTATION_INVALID], reason=str(exc))

    flags: list[str] = []
    if not biometric_only(hw):
        flags.append(TrustFlag.KEY_NOT_BIOMETRIC)
    rot = hw.root_of_trust
    if rot is None or not rot.device_locked or rot.verified_boot_state != BOOT_VERIFIED:
        flags.append(TrustFlag.INTEGRITY_DOUBTFUL)
    return AttestationResult(flags=flags, security_level=kd.security_level)


def biometric_only(hw: AuthorizationList) -> bool:
    """True if the hardware requires a strong biometric, and only that, for every use."""
    if hw.no_auth_required or hw.user_auth_type is None:
        return False
    if not hw.user_auth_type & AUTH_FINGERPRINT or hw.user_auth_type & AUTH_PASSWORD:
        return False
    return not hw.auth_timeout  # absent or 0: authorise each signature separately


class ChallengeCheck:
    """Checks the challenge inside an attestation against the one issued to this user."""

    def __init__(self, key: bytes, user_id: uuid.UUID, now: datetime) -> None:
        self._key, self._user_id, self._now = key, user_id, now

    def __call__(self, challenge: bytes) -> bool:
        return challenge_valid(self._key, challenge, self._user_id, self._now)
