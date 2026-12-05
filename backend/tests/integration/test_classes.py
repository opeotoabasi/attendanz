"""Classes, rep codes and assistant reps (ADR 0013)."""

from datetime import timedelta

from sqlalchemy import text

from tests.integration.conftest import (
    ASSISTANT,
    OUTSIDER,
    REP,
    STUDENT,
    STUDENT2,
    Api,
    Course,
)

# --- rep codes -----------------------------------------------------------------------------


def test_code_makes_the_student_rep_of_their_class(api: Api) -> None:
    rep = api.sign_in(REP)
    student = api.sign_in(STUDENT)
    assert api.client.get("/classes/mine", headers=student).status_code == 404

    klass = api.claim(rep)
    assert (klass["dept"], klass["entry_year"], klass["name"]) == ("CSC", 2021, "CSC 2021")
    assert klass["my_role"] == "rep"

    # Classmates are members automatically, whether they signed in before or after.
    mine = api.client.get("/classes/mine", headers=student).json()
    assert (mine["id"], mine["my_role"], mine["rep_name"]) == (klass["id"], "member", "Obi")
    later = api.client.get("/classes/mine", headers=api.sign_in(STUDENT2)).json()
    assert later["id"] == klass["id"]
    # Another department's student is not.
    assert api.client.get("/classes/mine", headers=api.sign_in(OUTSIDER)).status_code == 404


def test_code_accepts_sloppy_typing(api: Api) -> None:
    rep = api.sign_in(REP)
    code = api.rep_code()
    sloppy = " " + code.lower().replace("-", " ").replace("0", "o").replace("1", "l") + " "
    r = api.client.post("/classes/claim", json={"code": sloppy}, headers=rep)
    assert r.status_code == 200, r.text


def test_code_only_works_for_its_own_class(api: Api) -> None:
    code = api.rep_code("EEG/2021")
    r = api.client.post("/classes/claim", json={"code": code}, headers=api.sign_in(REP))
    assert r.status_code == 400
    r = api.client.post("/classes/claim", json={"code": code}, headers=api.sign_in(OUTSIDER))
    assert r.status_code == 200


def test_code_works_once(api: Api) -> None:
    code = api.rep_code()
    assert (
        api.client.post("/classes/claim", json={"code": code}, headers=api.sign_in(REP)).status_code
        == 200
    )
    r = api.client.post("/classes/claim", json={"code": code}, headers=api.sign_in(STUDENT))
    assert r.status_code == 400


def test_code_expires(api: Api) -> None:
    code = api.rep_code()
    api.clock.advance(timedelta(days=31).total_seconds())
    r = api.client.post("/classes/claim", json={"code": code}, headers=api.sign_in(REP))
    assert r.status_code == 400


def test_new_code_cancels_unused_old_one(api: Api) -> None:
    old = api.rep_code()
    new = api.rep_code()
    rep = api.sign_in(REP)
    assert api.client.post("/classes/claim", json={"code": old}, headers=rep).status_code == 400
    assert api.client.post("/classes/claim", json={"code": new}, headers=rep).status_code == 200


def test_wrong_guesses_are_limited(api: Api) -> None:
    rep = api.sign_in(REP)
    for _ in range(5):
        r = api.client.post("/classes/claim", json={"code": "CSC21-AAAA-AAAA"}, headers=rep)
        assert r.status_code == 400
    code = api.rep_code()
    r = api.client.post("/classes/claim", json={"code": code}, headers=rep)
    assert r.status_code == 429  # even a right code, until the hour has passed
    api.clock.advance(3601)
    rep = api.sign_in(REP)
    assert api.client.post("/classes/claim", json={"code": code}, headers=rep).status_code == 200


def test_codes_are_stored_hashed(api: Api) -> None:
    code = api.rep_code()
    with api.engine.connect() as conn:
        stored = conn.execute(text("SELECT code_hash FROM rep_codes")).scalars().all()
    assert all(code.encode() not in bytes(h) for h in stored)


def test_staff_cannot_claim(api: Api) -> None:
    from tests.integration.conftest import LECTURER

    r = api.client.post(
        "/classes/claim", json={"code": api.rep_code()}, headers=api.sign_in(LECTURER)
    )
    assert r.status_code == 403


def test_new_rep_takes_over_and_assistants_stay(api: Api, course: Course) -> None:
    new_rep = api.sign_in(STUDENT)
    klass = api.claim(new_rep)
    assert klass["my_role"] == "rep"
    old = api.client.get("/classes/mine", headers=course.rep).json()
    assert old["my_role"] == "member"
    # The old rep can no longer run the class; the assistant still can.
    r = api.client.post("/sessions", json={"course_id": course.id}, headers=course.rep)
    assert r.status_code == 403
    r = api.client.post("/sessions", json={"course_id": course.id}, headers=course.assistant)
    assert r.status_code == 201


def test_assistant_becomes_rep_with_a_code(api: Api, course: Course) -> None:
    assert api.claim(course.assistant)["my_role"] == "rep"
    members = api.client.get(f"/classes/{course.class_id}/members", headers=course.assistant)
    roles = {m["email"]: m["role"] for m in members.json()}
    assert roles[ASSISTANT] == "rep"
    assert roles[REP] == "member"


# --- class management ----------------------------------------------------------------------


def test_members_list_shows_roles(api: Api, course: Course) -> None:
    rows = api.client.get(f"/classes/{course.class_id}/members", headers=course.rep).json()
    assert {r["email"]: r["role"] for r in rows} == {
        REP: "rep",
        ASSISTANT: "assistant",
        STUDENT: "member",
        STUDENT2: "member",
    }
    assert all(r["signed_up"] for r in rows)
    assert {r["matric_no"] for r in rows} >= {"CSC/2021/045"}


def test_ordinary_members_cannot_manage(api: Api, course: Course) -> None:
    student = api.sign_in(STUDENT)
    for method, path, body in [
        ("get", f"/classes/{course.class_id}/members", None),
        ("patch", f"/classes/{course.class_id}", {"name": "X"}),
        ("post", f"/classes/{course.class_id}/assistants", {"email": STUDENT2}),
        ("post", f"/classes/{course.class_id}/courses", {"code": "CSC402", "title": "X"}),
    ]:
        r = api.client.request(method, path, json=body, headers=student)
        assert r.status_code == 403, path


def test_assistants_cannot_appoint_or_remove_assistants(api: Api, course: Course) -> None:
    r = api.client.post(
        f"/classes/{course.class_id}/assistants", json={"email": STUDENT}, headers=course.assistant
    )
    assert r.status_code == 403


def test_rep_appoints_and_removes_assistants(api: Api, course: Course) -> None:
    r = api.client.post(
        f"/classes/{course.class_id}/assistants", json={"email": STUDENT}, headers=course.rep
    )
    assert r.json()["role"] == "assistant"
    # Only classmates.
    r = api.client.post(
        f"/classes/{course.class_id}/assistants", json={"email": OUTSIDER}, headers=course.rep
    )
    assert r.status_code == 400
    rows = api.client.get(f"/classes/{course.class_id}/members", headers=course.rep).json()
    assistant_id = next(m["user_id"] for m in rows if m["email"] == ASSISTANT)
    r = api.client.delete(
        f"/classes/{course.class_id}/assistants/{assistant_id}", headers=course.rep
    )
    assert r.status_code == 204
    r = api.client.post("/sessions", json={"course_id": course.id}, headers=course.assistant)
    assert r.status_code == 403


def test_assistant_can_be_appointed_before_signing_up(api: Api, course: Course) -> None:
    email = "n.new.csc2021111@student.oauife.edu.ng"
    r = api.client.post(
        f"/classes/{course.class_id}/assistants", json={"email": email}, headers=course.rep
    )
    assert (r.json()["role"], r.json()["signed_up"]) == ("assistant", False)
    # When they sign in, they can run the class.
    r = api.client.post("/sessions", json={"course_id": course.id}, headers=api.sign_in(email))
    assert r.status_code == 201


def test_runner_renames_class(api: Api, course: Course) -> None:
    r = api.client.patch(
        f"/classes/{course.class_id}", json={"name": "  CSC  Part 3 "}, headers=course.assistant
    )
    assert r.json()["name"] == "CSC Part 3"
