"""The attendance register and its CSV files."""

import csv
import io
from typing import Any

from attendanz.crypto.token import window_at
from attendanz.register import safe_cell
from tests.integration.conftest import STUDENT, STUDENT2, Api, Course, start_session
from tests.phone import FakePhone


def _rows(body: bytes) -> list[dict[str, str]]:
    text = body.decode("utf-8")
    assert text.startswith("\ufeff")
    return list(csv.DictReader(io.StringIO(text[1:])))


def _attend(api: Api, course: Course) -> tuple[Any, dict[str, str]]:
    session = start_session(api, course)
    headers = api.sign_in(STUDENT)
    phone = FakePhone()
    api.bind(headers, phone)
    api.checkin(headers, phone.checkin(session=session, window=window_at(api.clock.now())))
    return session, headers


def test_session_register_lists_present_and_absent(api: Api, course: Course) -> None:
    session, _ = _attend(api, course)
    r = api.client.get(f"/sessions/{session.id}/register", headers=course.rep)
    assert r.status_code == 200, r.text
    states = {row["email"]: row["state"] for row in r.json()}
    assert states[STUDENT] == "present"
    assert states[STUDENT2] == "absent"
    assert len(states) == 4  # the whole class, rep and assistant included

    [held] = api.client.get(f"/courses/{course.id}/sessions", headers=course.rep).json()
    # The student, and whoever started it (ADR 0023).
    assert (held["present"], held["to_review"], held["not_accepted"]) == (2, 0, 0)


def test_csv_files(api: Api, course: Course) -> None:
    session, _ = _attend(api, course)
    r = api.client.get(f"/sessions/{session.id}/register.csv", headers=course.rep)
    assert r.headers["content-type"].startswith("text/csv")
    assert r.headers["content-disposition"].startswith('attachment; filename="CSC401-')
    by_email = {row["email"]: row for row in _rows(r.content)}
    assert by_email[STUDENT]["state"] == "present"
    assert by_email[STUDENT]["matric_no"] == "CSC/2021/045"
    assert by_email[STUDENT2]["checked_in_at"] == ""

    r = api.client.get(f"/courses/{course.id}/register.csv", headers=course.rep)
    assert 'filename="CSC401-attendance.csv"' in r.headers["content-disposition"]
    row = {x["email"]: x for x in _rows(r.content)}[STUDENT]
    assert (row["present"], row["sessions"]) == ("1", "1")
    assert row["2026-12-03 10:00"] == "present"  # Nigerian time


def test_a_name_cannot_become_a_formula(api: Api, course: Course) -> None:
    headers = api.sign_in(STUDENT)
    r = api.client.patch("/auth/me", json={"name": "=HYPERLINK(1)"}, headers=headers)
    assert r.status_code == 200, r.text
    r = api.client.get(f"/courses/{course.id}/register.csv", headers=course.rep)
    assert {x["email"]: x["name"] for x in _rows(r.content)}[STUDENT] == "'=HYPERLINK(1)"
    assert [safe_cell(v) for v in ("-1", "+1", "@a", "a=b")] == ["'-1", "'+1", "'@a", "a=b"]


def test_only_reps_and_assistants(api: Api, course: Course) -> None:
    session, headers = _attend(api, course)
    for url in (
        f"/sessions/{session.id}/register",
        f"/sessions/{session.id}/register.csv",
        f"/courses/{course.id}/register.csv",
        f"/courses/{course.id}/sessions",
    ):
        assert api.client.get(url, headers=headers).status_code == 403, url


def test_arrivals_are_newest_first_and_can_skip_earlier_ones(api: Api, course: Course) -> None:
    session = start_session(api, course)
    api.clock.advance(seconds=20)
    headers, ada_phone = api.sign_in(STUDENT), FakePhone()
    api.bind(headers, ada_phone)
    api.checkin(headers, ada_phone.checkin(session=session, window=window_at(api.clock.now())))
    url = f"/sessions/{session.id}/arrivals"
    first = api.client.get(url, headers=course.rep).json()
    assert (first["students"], first["checked_in"], first["to_review"]) == (4, 2, 0)
    bello, starter = first["arrivals"]
    assert starter["state"] == "present"  # ADR 0023
    assert (bello["matric_no"], bello["state"]) == ("CSC/2021/045", "present")
    assert "email" not in bello

    api.clock.advance(seconds=20)
    other, phone = api.sign_in(STUDENT2), FakePhone()
    api.bind(other, phone)
    api.checkin(other, phone.checkin(session=session, window=window_at(api.clock.now())))
    both = api.client.get(url, headers=course.rep).json()
    assert [a["matric_no"] for a in both["arrivals"]] == [
        "CSC/2021/067",
        "CSC/2021/045",
        starter["matric_no"],
    ]
    later = api.client.get(url, params={"after": bello["received_at"]}, headers=course.rep).json()
    assert [a["matric_no"] for a in later["arrivals"]] == ["CSC/2021/067"]
    assert later["checked_in"] == 3  # the totals are always of everyone

    assert api.client.get(url, headers=headers).status_code == 403
    naive = api.client.get(url, params={"after": "2026-12-03T09:00:00"}, headers=course.rep)
    assert naive.status_code == 422


def test_a_student_sees_their_own_attendance(api: Api, course: Course) -> None:
    session, headers = _attend(api, course)
    absent = api.sign_in(STUDENT2)

    def mine(who: dict[str, str]) -> tuple[int, int]:
        [row] = api.client.get("/me/attendance", headers=who).json()
        assert row["code"] == "CSC401"
        return row["held"], row["present"]

    # While the session is open, only those already in have it counted.
    assert mine(headers) == (1, 1)
    assert mine(absent) == (0, 0)
    api.client.post(f"/sessions/{session.id}/end", headers=course.rep)
    assert mine(absent) == (1, 0)

    # Classes outside the semester dates are left out.
    r = api.client.patch(
        f"/classes/{course.class_id}",
        json={"semester_start": "2027-01-11", "semester_end": "2027-04-30"},
        headers=course.rep,
    )
    assert r.status_code == 200, r.text
    assert mine(headers) == (0, 0)


def _plain_names(rows: list[dict[str, Any]]) -> list[str]:
    return [(row["name"] or "").casefold() for row in rows]


def test_the_register_can_be_ordered_by_name(api: Api, course: Course) -> None:
    session, _ = _attend(api, course)
    by_matric = api.client.get(f"/sessions/{session.id}/register", headers=course.rep).json()
    assert [r["matric_no"] for r in by_matric] == sorted(r["matric_no"] for r in by_matric)

    r = api.client.get(f"/sessions/{session.id}/register?order=name", headers=course.rep)
    assert r.status_code == 200, r.text
    by_name = r.json()
    assert {x["user_id"] for x in by_name} == {x["user_id"] for x in by_matric}
    assert _plain_names(by_name) == sorted(_plain_names(by_name))
    assert [x["user_id"] for x in by_name] != [x["user_id"] for x in by_matric]


def test_an_unknown_order_is_refused(api: Api, course: Course) -> None:
    session, _ = _attend(api, course)
    r = api.client.get(f"/sessions/{session.id}/register?order=height", headers=course.rep)
    assert r.status_code == 422


def test_csv_files_follow_the_order_too(api: Api, course: Course) -> None:
    session, _ = _attend(api, course)
    for url in (f"/sessions/{session.id}/register.csv", f"/courses/{course.id}/register.csv"):
        names = [
            (x["name"] or "").casefold()
            for x in _rows(api.client.get(f"{url}?order=name", headers=course.rep).content)
        ]
        assert names == sorted(names), url
        matrics = [x["matric_no"] for x in _rows(api.client.get(url, headers=course.rep).content)]
        assert matrics == sorted(matrics), url
