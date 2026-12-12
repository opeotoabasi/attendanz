import base64
import uuid
from collections.abc import Iterator
from dataclasses import dataclass
from typing import Any

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import Engine
from sqlalchemy.orm import Session

from attendanz import rep_codes
from attendanz.clock import FixedClock
from attendanz.config import Settings
from attendanz.mailer import MemoryMailer
from attendanz.main import create_app
from attendanz.notifier import MemoryNotifier
from tests.attest import TEST_CA, KeyProps
from tests.conftest import make_settings
from tests.phone import FakePhone

# Staff sign-in is off by default; the test settings allow this made-up staff domain.
LECTURER = "b.okafor@staff.example.edu.ng"
# Class CSC/2021: the rep, an assistant rep and two students.
REP = "c.obi.csc2021001@student.oauife.edu.ng"
ASSISTANT = "d.eze.csc2021002@student.oauife.edu.ng"
STUDENT = "a.bello.csc2021045@student.oauife.edu.ng"
STUDENT2 = "t.ade.csc2021067@student.oauife.edu.ng"
# Another class (EEG/2021).
OUTSIDER = "z.musa.eeg2021099@student.oauife.edu.ng"


@dataclass
class Api:
    client: TestClient
    mailer: MemoryMailer
    clock: FixedClock
    settings: Settings
    engine: Engine
    notifier: MemoryNotifier

    def sign_in(self, email: str, consent: bool = True) -> dict[str, str]:
        r = self.client.post("/auth/request-code", json={"email": email})
        assert r.status_code == 202, r.text
        r = self.client.post(
            "/auth/verify-code",
            json={"email": email, "code": self.mailer.sent[email], "consent": consent},
        )
        assert r.status_code == 200, r.text
        return {"Authorization": f"Bearer {r.json()['access_token']}"}

    def bind(
        self,
        headers: dict[str, str],
        phone: FakePhone,
        props: KeyProps | None = None,
        *,
        attest: bool = True,
    ) -> dict[str, Any]:
        """Bind `phone` the way the app does: fetch a challenge, create the key with it
        (here: a test attestation chain), send key + chain. `props` changes what the fake
        hardware reports; attest=False sends no chain at all."""
        body: dict[str, Any] = {"public_key": phone.public_key_b64}
        if attest:
            r = self.client.post("/devices/challenge", headers=headers)
            assert r.status_code == 200, r.text
            props = props or KeyProps()
            props.challenge = base64.b64decode(r.json()["challenge"])
            body["attestation"] = TEST_CA.chain(phone.key.public_key(), props)
        r = self.client.post("/devices", json=body, headers=headers)
        assert r.status_code == 201, r.text
        phone.device_id = uuid.UUID(r.json()["device_id"])
        out: dict[str, Any] = r.json()
        return out

    def rep_code(self, cls: str = "CSC/2021") -> str:
        """What the admin's scripts/rep_codes.py hands out."""
        dept, year = rep_codes.parse_class(cls)
        with Session(self.engine) as db:
            code = rep_codes.issue(db, self.settings, self.clock.now(), dept, year)
            db.commit()
        return code

    def claim(self, headers: dict[str, str], cls: str = "CSC/2021") -> dict[str, Any]:
        r = self.client.post("/classes/claim", json={"code": self.rep_code(cls)}, headers=headers)
        assert r.status_code == 200, r.text
        out: dict[str, Any] = r.json()
        return out

    def checkin(self, headers: dict[str, str], *items: dict[str, Any]) -> list[dict[str, Any]]:
        r = self.client.post("/checkins", json={"checkins": list(items)}, headers=headers)
        assert r.status_code == 200, r.text
        results: list[dict[str, Any]] = r.json()["results"]
        return results


@pytest.fixture
def api(clean_db: Engine, database_url: str, clock: FixedClock) -> Iterator[Api]:
    settings = make_settings(database_url)
    mailer, notifier = MemoryMailer(), MemoryNotifier()
    app = create_app(
        settings,
        clock=clock,
        mailer=mailer,
        notifier=notifier,
        engine=clean_db,
        attestation_roots=TEST_CA.roots,
    )
    with TestClient(app, client=("203.0.113.7", 50000)) as client:
        yield Api(
            client=client,
            mailer=mailer,
            clock=clock,
            settings=settings,
            engine=clean_db,
            notifier=notifier,
        )


@dataclass
class Course:
    id: str
    class_id: str
    rep: dict[str, str]
    assistant: dict[str, str]


@pytest.fixture
def course(api: Api) -> Course:
    """Class CSC/2021 set up by its rep, with an assistant rep and a course, CSC401. STUDENT
    and STUDENT2 take it as class members once they have signed in."""
    rep = api.sign_in(REP)
    klass = api.claim(rep)
    r = api.client.post(
        f"/classes/{klass['id']}/assistants", json={"email": ASSISTANT}, headers=rep
    )
    assert r.status_code == 200, r.text
    r = api.client.post(
        f"/classes/{klass['id']}/courses",
        json={"code": "csc401", "title": "Compilers"},
        headers=rep,
    )
    assert r.status_code == 201, r.text
    for email in (STUDENT, STUDENT2):
        api.sign_in(email)
    return Course(
        id=r.json()["id"], class_id=klass["id"], rep=rep, assistant=api.sign_in(ASSISTANT)
    )


@dataclass
class LiveSession:
    id: uuid.UUID
    secret: bytes
    short_id: int
    body: dict[str, Any]


def start_session(
    api: Api, course: Course, headers: dict[str, str] | None = None, tier: str = "lecture"
) -> LiveSession:
    r = api.client.post(
        "/sessions",
        json={"course_id": course.id, "tier": tier},
        headers=headers or course.assistant,
    )
    assert r.status_code == 201, r.text
    body = r.json()
    return LiveSession(
        id=uuid.UUID(body["session_id"]),
        secret=base64.b64decode(body["secret"]),
        short_id=int(body["short_id"], 16),
        body=body,
    )


@pytest.fixture
def session(api: Api, course: Course) -> LiveSession:
    return start_session(api, course)
