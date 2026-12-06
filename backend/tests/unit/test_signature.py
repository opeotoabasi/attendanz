import dataclasses
import os
import uuid

import pytest
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec, rsa

from attendanz.checkins.schemas import RoomSignal
from attendanz.crypto.signature import (
    InvalidPublicKey,
    Proof,
    SignedFields,
    canonical_message,
    load_device_public_key,
    verify_signature,
)
from attendanz.crypto.token import ROOM_SIGNALS


def spki(key: ec.EllipticCurvePrivateKey | rsa.RSAPrivateKey) -> bytes:
    return key.public_key().public_bytes(
        serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo
    )


FIELDS = SignedFields(
    short_id=0x0A2B3C4D,
    proofs=(Proof("audio", 117650161, bytes(6)), Proof("ble", 117650160, bytes(10))),
    device_id=uuid.UUID("9c8b7a6f-5e4d-4c3b-9a29-18f7e6d5c4b3"),
    client_timestamp_ms=1_764_752_403_250,
    gps=None,
    queued=True,
    nonce=bytes(16),
)


def sign(key: ec.EllipticCurvePrivateKey, f: SignedFields) -> bytes:
    return key.sign(canonical_message(f), ec.ECDSA(hashes.SHA256()))


def test_canonical_message_exact_format() -> None:
    assert canonical_message(FIELDS).decode() == (
        "attendanz-checkin-v3\n"
        "short_id=0a2b3c4d\n"
        "proof=audio,117650161,AAAAAAAA\n"
        "proof=ble,117650160,AAAAAAAAAAAAAA==\n"
        "device_id=9c8b7a6f-5e4d-4c3b-9a29-18f7e6d5c4b3\n"
        "client_timestamp=1764752403250\n"
        "gps=\n"
        "queued=1\n"
        "nonce=AAAAAAAAAAAAAAAAAAAAAA=="
    )


def test_short_id_out_of_range_refused() -> None:
    with pytest.raises(ValueError):
        canonical_message(dataclasses.replace(FIELDS, short_id=2**32))


@pytest.mark.parametrize(
    "proofs",
    [
        (),
        (Proof("wifi", 1, bytes(10)),),
        (Proof("gps", 1, bytes(10)),),
        (Proof("ble", 1, bytes(10)), Proof("audio", 1, bytes(6))),  # not sorted
        (Proof("ble", 1, bytes(10)), Proof("ble", 2, bytes(10))),
        (Proof("audio", 1, bytes(10)),),  # sound tokens are 6 bytes
        (Proof("qr", 1, bytes(6)),),
        (Proof("ble", -1, bytes(10)),),
    ],
)
def test_bad_proofs_refused(proofs: tuple[Proof, ...]) -> None:
    with pytest.raises(ValueError):
        canonical_message(dataclasses.replace(FIELDS, proofs=proofs))


def test_schema_signals_match_token_signals() -> None:
    assert set(RoomSignal.__args__) == set(ROOM_SIGNALS)  # type: ignore[attr-defined]


def test_valid_signature_verifies() -> None:
    key = ec.generate_private_key(ec.SECP256R1())
    assert verify_signature(spki(key), canonical_message(FIELDS), sign(key, FIELDS))


@pytest.mark.parametrize(
    "change",
    [
        {"short_id": FIELDS.short_id + 1},
        {"proofs": (Proof("audio", 117650161, bytes(6)), Proof("ble", 117650161, bytes(10)))},
        {"proofs": (Proof("audio", 117650161, bytes(6)), Proof("ble", 117650160, b"\x01" * 10))},
        {"proofs": (Proof("ble", 117650160, bytes(10)),)},
        {"proofs": (*FIELDS.proofs, Proof("qr", 117650160, bytes(10)))},
        {"device_id": uuid.uuid4()},
        {"client_timestamp_ms": FIELDS.client_timestamp_ms + 1},
        {"gps": "6.5,3.3,10"},
        {"queued": False},
        {"nonce": os.urandom(16)},
    ],
)
def test_any_changed_field_breaks_signature(change: dict[str, object]) -> None:
    key = ec.generate_private_key(ec.SECP256R1())
    sig = sign(key, FIELDS)
    tampered = dataclasses.replace(FIELDS, **change)  # type: ignore[arg-type]
    assert not verify_signature(spki(key), canonical_message(tampered), sig)


def test_wrong_key_fails() -> None:
    key = ec.generate_private_key(ec.SECP256R1())
    other = ec.generate_private_key(ec.SECP256R1())
    assert not verify_signature(spki(other), canonical_message(FIELDS), sign(key, FIELDS))


def test_garbage_signature_fails() -> None:
    key = ec.generate_private_key(ec.SECP256R1())
    assert not verify_signature(spki(key), canonical_message(FIELDS), b"\x30\x00")
    assert not verify_signature(spki(key), canonical_message(FIELDS), os.urandom(70))


def test_malformed_public_key_fails() -> None:
    key = ec.generate_private_key(ec.SECP256R1())
    sig = sign(key, FIELDS)
    assert not verify_signature(b"not a key", canonical_message(FIELDS), sig)
    with pytest.raises(InvalidPublicKey):
        load_device_public_key(b"not a key")


def test_other_curves_and_rsa_refused() -> None:
    with pytest.raises(InvalidPublicKey):
        load_device_public_key(spki(ec.generate_private_key(ec.SECP384R1())))
    with pytest.raises(InvalidPublicKey):
        load_device_public_key(spki(rsa.generate_private_key(65537, 2048)))
