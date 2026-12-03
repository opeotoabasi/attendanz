"""Key attestation (ADR 0011): parsing, chain checks and the trust flags they produce."""

import base64
import dataclasses
import re
import uuid
from datetime import UTC, datetime, timedelta
from pathlib import Path

import pytest
from cryptography import x509
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import ec

from attendanz.attestation import (
    AttestationResult,
    SecurityLevel,
    TrustFlag,
    challenge_valid,
    google_roots,
    issue_challenge,
    verify_attestation,
)
from tests.attest import TEST_CA, KeyProps

DATA = Path(__file__).resolve().parents[1] / "data" / "attestation"
NOW = datetime(2026, 12, 3, 9, 0, tzinfo=UTC)
CHALLENGE = b"server challenge"


def spki(key: ec.EllipticCurvePublicKey | x509.Certificate) -> bytes:
    pub = key.public_key() if isinstance(key, x509.Certificate) else key
    return pub.public_bytes(
        serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo
    )


def judge(props: KeyProps, *, chain: list[str] | None = None) -> AttestationResult:
    key = ec.generate_private_key(ec.SECP256R1()).public_key()
    props = dataclasses.replace(props, challenge=props.challenge or CHALLENGE)
    return verify_attestation(
        chain if chain is not None else TEST_CA.chain(key, props),
        spki(key),
        roots=TEST_CA.roots,
        now=NOW,
        challenge_ok=lambda c: c == CHALLENGE,
    )


# --- what our app asks for ------------------------------------------------------------------


@pytest.mark.parametrize("level", [1, 2])
def test_hardware_biometric_key_on_locked_phone_has_no_flags(level: int) -> None:
    r = judge(KeyProps(security_level=level))
    assert r.flags == []
    assert r.security_level is (SecurityLevel.TEE if level == 1 else SecurityLevel.STRONGBOX)


# --- key not protected by a strong biometric alone (ADR 0010) ------------------------------


@pytest.mark.parametrize(
    "props",
    [
        KeyProps(no_auth_required=True, user_auth_type=None),  # phone without strong biometric
        KeyProps(user_auth_type=None),
        KeyProps(user_auth_type=1),  # PIN/pattern/password only
        KeyProps(user_auth_type=3),  # biometric OR PIN: a PIN is never acceptable
        KeyProps(user_auth_type=0xFFFFFFFF),  # any
        KeyProps(auth_timeout=30),  # unlocked for 30 s, not per signature
    ],
)
def test_key_not_biometric_only_is_flagged(props: KeyProps) -> None:
    assert judge(props).flags == [TrustFlag.KEY_NOT_BIOMETRIC]


def test_auth_timeout_zero_is_per_use() -> None:
    assert judge(KeyProps(auth_timeout=0)).flags == []


# --- phone integrity ----------------------------------------------------------------------


@pytest.mark.parametrize(
    "props",
    [
        KeyProps(device_locked=False),  # unlocked bootloader
        KeyProps(boot_state=1),  # self-signed (custom ROM)
        KeyProps(boot_state=2),  # unverified
        KeyProps(with_root_of_trust=False),
    ],
)
def test_doubtful_integrity_is_flagged(props: KeyProps) -> None:
    assert judge(props).flags == [TrustFlag.INTEGRITY_DOUBTFUL]


def test_flags_combine() -> None:
    assert judge(KeyProps(no_auth_required=True, device_locked=False)).flags == [
        TrustFlag.KEY_NOT_BIOMETRIC,
        TrustFlag.INTEGRITY_DOUBTFUL,
    ]


# --- invalid attestation ------------------------------------------------------------------


def test_missing_attestation() -> None:
    key = ec.generate_private_key(ec.SECP256R1()).public_key()
    chains: tuple[list[str] | None, ...] = (None, [])
    for chain in chains:
        r = verify_attestation(chain, spki(key), roots=TEST_CA.roots, now=NOW, challenge_ok=bool)
        assert r.flags == [TrustFlag.ATTESTATION_MISSING]


@pytest.mark.parametrize(
    ("props", "reason"),
    [
        (KeyProps(security_level=0), "not in secure hardware"),
        (KeyProps(challenge=b"another challenge"), "challenge"),
        (KeyProps(curve=3), "P-256"),
        (KeyProps(algorithm=1), "P-256"),
        (KeyProps(purposes=(3,)), "cannot sign"),
    ],
)
def test_invalid_key_properties(props: KeyProps, reason: str) -> None:
    r = judge(props)
    assert r.flags == [TrustFlag.ATTESTATION_INVALID]
    assert r.reason is not None and reason in r.reason


def test_chain_for_another_key_is_invalid() -> None:
    other = ec.generate_private_key(ec.SECP256R1()).public_key()
    r = judge(KeyProps(), chain=TEST_CA.chain(other, KeyProps(challenge=CHALLENGE)))
    assert r.flags == [TrustFlag.ATTESTATION_INVALID]
    assert r.reason == "leaf key is not the key being bound"


def test_untrusted_root_is_invalid() -> None:
    key = ec.generate_private_key(ec.SECP256R1()).public_key()
    chain = TEST_CA.chain(key, KeyProps(challenge=CHALLENGE))
    r = verify_attestation(chain, spki(key), roots=google_roots(), now=NOW, challenge_ok=bool)
    assert r.flags == [TrustFlag.ATTESTATION_INVALID]
    assert r.reason == "chain does not end at a trusted root"


def test_broken_chain_is_invalid() -> None:
    key = ec.generate_private_key(ec.SECP256R1()).public_key()
    leaf, _inter, root = TEST_CA.chain(key, KeyProps(challenge=CHALLENGE))
    r = judge(KeyProps(), chain=[leaf, root])  # intermediate missing
    assert r.flags == [TrustFlag.ATTESTATION_INVALID]


def test_expired_intermediate_is_invalid() -> None:
    key = ec.generate_private_key(ec.SECP256R1()).public_key()
    chain = TEST_CA.expired_intermediate_chain(key, KeyProps(challenge=CHALLENGE))
    r = verify_attestation(
        chain, spki(key), roots=TEST_CA.roots, now=NOW, challenge_ok=lambda c: True
    )
    assert r.reason == "intermediate certificate out of date"


@pytest.mark.parametrize("chain", [["bm90IGEgY2VydA==", "bm90IGEgY2VydA=="], ["!!"] * 2, ["x"]])
def test_garbage_is_invalid_not_an_error(chain: list[str]) -> None:
    assert judge(KeyProps(), chain=chain).flags == [TrustFlag.ATTESTATION_INVALID]


# --- real chains from Google's samples ---------------------------------------------------


def _pem_blocks_b64(path: Path) -> list[str]:
    """The base64 body of each PEM block, without parsing the certificates."""
    text = path.read_text()
    return [
        "".join(m.split())
        for m in re.findall(
            r"-----BEGIN CERTIFICATE-----(.*?)-----END CERTIFICATE-----", text, re.S
        )
    ]


def test_google_sample_tee_chain_verifies_to_google_root() -> None:
    chain = _pem_blocks_b64(DATA / "google-sample-ec-tee.pem")
    leaf = x509.load_der_x509_certificate(base64.b64decode(chain[0]))
    r = verify_attestation(
        chain, spki(leaf), roots=google_roots(), now=NOW, challenge_ok=lambda c: c == b"abc"
    )
    # A development phone: key usable without authentication, bootloader unlocked.
    assert r.security_level is SecurityLevel.TEE
    assert r.flags == [TrustFlag.KEY_NOT_BIOMETRIC, TrustFlag.INTEGRITY_DOUBTFUL]


def test_google_sample_with_non_der_certificate_is_flagged_not_crashed() -> None:
    chain = _pem_blocks_b64(DATA / "google-sample-ec-strongbox.pem")
    r = verify_attestation(
        chain, b"unused", roots=google_roots(), now=NOW, challenge_ok=lambda c: True
    )
    assert r.flags == [TrustFlag.ATTESTATION_INVALID]


def test_google_roots_loaded() -> None:
    assert len(google_roots()) >= 2


# --- challenge ----------------------------------------------------------------------------


def test_challenge_round_trip_and_limits() -> None:
    key, user = b"k" * 32, uuid.uuid4()
    challenge, expires = issue_challenge(key, user, NOW)
    assert len(challenge) == 57
    assert expires == int(NOW.timestamp()) + 600
    assert challenge_valid(key, challenge, user, NOW + timedelta(minutes=10))
    assert not challenge_valid(key, challenge, user, NOW + timedelta(minutes=10, seconds=1))
    assert not challenge_valid(key, challenge, uuid.uuid4(), NOW)  # another student
    assert not challenge_valid(b"x" * 32, challenge, user, NOW)  # another server key
    tampered = challenge[:20] + bytes([challenge[20] ^ 1]) + challenge[21:]
    assert not challenge_valid(key, tampered, user, NOW)
    assert not challenge_valid(key, challenge[:-1], user, NOW)


def test_challenges_are_unique() -> None:
    user = uuid.uuid4()
    assert issue_challenge(b"k" * 32, user, NOW)[0] != issue_challenge(b"k" * 32, user, NOW)[0]
