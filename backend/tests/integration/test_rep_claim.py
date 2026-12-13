"""Saying you are the class rep, and the class's invite page (ADR 0028)."""

from typing import Any

from tests.integration.conftest import REP, STUDENT, Api, Course


def _start(api: Api, headers: dict[str, str]) -> Any:
    return api.client.post("/classes/start", headers=headers)


def test_the_first_to_say_so_runs_the_class(api: Api) -> None:
    first = api.sign_in(STUDENT)
    r = _start(api, first)
    assert r.status_code == 200, r.text
    assert (r.json()["my_role"], r.json()["name"]) == ("rep", "CSC 2021")
    assert _start(api, first).status_code == 200  # asking again changes nothing

    late = _start(api, api.sign_in(REP))
    assert late.status_code == 409
    assert "already has a class rep" in late.json()["detail"]


def test_a_class_with_a_coded_rep_cannot_be_claimed(api: Api, course: Course) -> None:
    assert _start(api, api.sign_in(STUDENT)).status_code == 409


def test_the_invite_page_shows_the_class_and_no_people(api: Api, course: Course) -> None:
    r = api.client.get("/join/csc-2021")
    assert r.status_code == 200
    assert "Join CSC 2021 on Attendanz" in r.text
    assert "@student" not in r.text
    assert "Download the app" not in r.text  # no file configured
    assert api.client.get("/join/abc-2021").status_code == 404
    assert api.client.get("/join/nonsense").status_code == 404
    assert api.client.get("/join/attendanz.apk").status_code == 404
