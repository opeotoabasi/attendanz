"""The printed registers: their text, many pages, and who may download them."""

import io
import re
from typing import Any

from pypdf import PdfReader
from sqlalchemy import text

from attendanz import pdf
from attendanz.crypto.token import window_at
from tests.integration.conftest import (
    ASSISTANT,
    REP,
    STUDENT,
    STUDENT2,
    Api,
    Course,
    start_session,
)
from tests.phone import FakePhone


def _text(pdf: bytes) -> str:
    return "\n".join(page.extract_text() for page in PdfReader(io.BytesIO(pdf)).pages)


def _pages(pdf: bytes) -> int:
    return len(PdfReader(io.BytesIO(pdf)).pages)


def _attend(api: Api, course: Course) -> tuple[Any, dict[str, str]]:
    session = start_session(api, course)
    headers = api.sign_in(STUDENT)
    phone = FakePhone()
    api.bind(headers, phone)
    api.checkin(headers, phone.checkin(session=session, window=window_at(api.clock.now())))
    return session, headers


def _set_department(api: Api, course: Course, name: str | None) -> None:
    r = api.client.patch(
        f"/classes/{course.class_id}", json={"department_name": name}, headers=course.rep
    )
    assert r.status_code == 200, r.text


def test_session_sheet_has_the_heading_the_table_and_the_totals(api: Api, course: Course) -> None:
    _set_department(api, course, "Computer Science")
    session, _ = _attend(api, course)
    r = api.client.get(f"/sessions/{session.id}/register.pdf", headers=course.rep)
    assert r.status_code == 200, r.text
    assert r.headers["content-type"] == "application/pdf"
    assert r.headers["content-disposition"].startswith('attachment; filename="CSC401-')
    assert r.headers["cache-control"] == "no-store"
    assert r.content.startswith(b"%PDF")
    page = _text(r.content)
    for expected in (
        "Obafemi Awolowo University",
        "Department of Computer Science",
        "CSC401: Compilers",
        # The session started at 09:00:05 UTC, which is 10:00 in Lagos.
        "Date: Thursday 3 December 2026, 10:00",
        "Matric no.",
        "CSC/2021/045",
        "Present (2)",
        "Present 2 of 4",
        "Lecturer:",
        "Page 1 of 1",
        "Printed by",
    ):
        assert expected in page, expected
    assert "CSC/2021/067" not in page  # absent students are left out unless asked for


def test_absent_students_can_be_listed(api: Api, course: Course) -> None:
    session, _ = _attend(api, course)
    r = api.client.get(f"/sessions/{session.id}/register.pdf?absent=true", headers=course.rep)
    page = _text(r.content)
    assert "Absent (2)" in page
    assert "CSC/2021/067" in page


def test_a_department_code_is_used_until_the_rep_gives_the_full_name(
    api: Api, course: Course
) -> None:
    session, _ = _attend(api, course)
    page = _text(api.client.get(f"/sessions/{session.id}/register.pdf", headers=course.rep).content)
    assert "Department: CSC" in page


def test_yoruba_letters_and_markup_in_a_name_print_as_typed(api: Api, course: Course) -> None:
    session, headers = _attend(api, course)
    name = "Ọlá Ṣadé <b>&</b> Ẹ̀gbọ́n"
    assert api.client.patch("/auth/me", json={"name": name}, headers=headers).status_code == 200
    page = _text(api.client.get(f"/sessions/{session.id}/register.pdf", headers=course.rep).content)
    flat = re.sub(r"\s+", " ", page)
    assert "<b>&</b>" in flat
    # The dotted letters are there (as a letter, or a letter and a combining dot).
    assert "Ọlá" in page or "Ọlá" in page
    assert "Ṣadé" in page or "Ṣadé" in page


def test_a_hundred_check_ins_run_over_pages_with_the_headings_repeated(
    api: Api, course: Course
) -> None:
    session, _ = _attend(api, course)
    # 300 more students on the course, each checked in straight in the database.
    with api.engine.begin() as conn:
        for i in range(300):
            conn.execute(
                text(
                    "INSERT INTO users "
                    "(id, email, matric_no, name, dept, entry_year, role, created_at) "
                    "VALUES (gen_random_uuid(), :e, :m, :n, 'CSC', 2021, 'student', now())"
                ),
                {
                    "e": f"x{i}.csc2021{100 + i}@student.oauife.edu.ng",
                    "m": f"CSC/2021/{100 + i}",
                    "n": f"Student Number {i}",
                },
            )
    r = api.client.get(f"/sessions/{session.id}/register.pdf?absent=true", headers=course.rep)
    assert r.status_code == 200
    assert _pages(r.content) >= 5
    page = _text(r.content)
    assert page.count("Matric no.") >= 5  # the table's heading starts every page
    assert "Page 1 of" in page and f"Page {_pages(r.content)} of {_pages(r.content)}" in page


def test_course_summary_counts_attendance(api: Api, course: Course) -> None:
    first, _ = _attend(api, course)
    api.client.post(f"/sessions/{first.id}/end", headers=course.rep)
    api.clock.advance(seconds=3600)
    rep, assistant = api.sign_in(REP), api.sign_in(ASSISTANT)  # the old tokens have expired
    start_session(api, course, assistant)  # a second class that no student attended
    r = api.client.get(f"/courses/{course.id}/register.pdf", headers=rep)
    assert r.status_code == 200, r.text
    page = _text(r.content)
    assert "Attendance summary" in page
    assert "(2 classes)" in page
    row = re.sub(r"\s+", " ", page)
    assert re.search(r"CSC/2021/045 .* 1 2 50%", row), row
    assert re.search(r"CSC/2021/067 .* 0 2 0%", row), row


def test_course_pdf_can_be_cut_by_date_and_carry_every_sheet(api: Api, course: Course) -> None:
    _attend(api, course)
    plain = api.client.get(f"/courses/{course.id}/register.pdf", headers=course.rep).content
    detailed = api.client.get(
        f"/courses/{course.id}/register.pdf?detail=true", headers=course.rep
    ).content
    assert _pages(detailed) > _pages(plain)
    assert "Present (2)" in _text(detailed)
    empty = api.client.get(
        f"/courses/{course.id}/register.pdf?start=2030-01-01&end=2030-01-31", headers=course.rep
    )
    assert "No attendance was taken in this period." in _text(empty.content)
    backwards = api.client.get(
        f"/courses/{course.id}/register.pdf?start=2030-02-01&end=2030-01-01", headers=course.rep
    )
    assert backwards.status_code == 422


def test_only_reps_and_assistants_get_pdfs(api: Api, course: Course) -> None:
    session, headers = _attend(api, course)
    for url in (f"/sessions/{session.id}/register.pdf", f"/courses/{course.id}/register.pdf"):
        assert api.client.get(url, headers=headers).status_code == 403
        assert api.client.get(url, headers=api.sign_in(STUDENT2)).status_code == 403
        assert api.client.get(url, headers=course.assistant).status_code == 200


def test_the_school_name_comes_from_settings(api: Api, course: Course) -> None:
    session, _ = _attend(api, course)
    api.client.app.state.settings.school_name = "Example University"  # type: ignore[attr-defined]
    page = _text(api.client.get(f"/sessions/{session.id}/register.pdf", headers=course.rep).content)
    assert "Example University" in page


def test_department_name_is_saved_trimmed_and_can_be_cleared(api: Api, course: Course) -> None:
    _set_department(api, course, "  Computer   Science ")
    me = api.client.get("/classes/mine", headers=course.rep).json()
    assert me["department_name"] == "Computer Science"
    _set_department(api, course, "")
    assert api.client.get("/classes/mine", headers=course.rep).json()["department_name"] is None
    assert (
        api.client.patch(
            f"/classes/{course.class_id}", json={"name": "CSC 2021"}, headers=course.rep
        ).status_code
        == 200
    )


def _sheet_pdf(api: Api, course: Course, headers: dict[str, str]) -> bytes:
    r = api.client.get(f"/courses/{course.id}/sheet.pdf", headers=headers)
    assert r.status_code == 200, r.text
    return r.content


def _hold_classes(api: Api, course: Course, count: int) -> None:
    for _ in range(count):
        rep = api.sign_in(REP)  # a day has passed: the old access token has run out
        session = start_session(api, course, rep)
        r = api.client.post(f"/sessions/{session.id}/end", headers=rep)
        assert r.status_code == 200, r.text
        api.clock.advance(24 * 3600)


def test_the_sheet_lists_everyone_by_matric_with_ticks(api: Api, course: Course) -> None:
    _set_department(api, course, "Computer Science")
    _attend(api, course)
    data = _sheet_pdf(api, course, course.rep)
    page = _text(data)
    for expected in (
        "Obafemi Awolowo University",
        "Department of Computer Science",
        "CSC401: Compilers",
        "4 students",
        "1 class",
        "Total",
        "Lecturer:",
    ):
        assert expected in page, expected
    matrics = re.findall(r"CSC/2021/\d{3}", page)
    assert matrics == sorted(matrics)
    assert len(matrics) == 4
    assert page.count("100%") == 2 and page.count("0%") >= 2
    first = PdfReader(io.BytesIO(data)).pages[0].mediabox
    assert first.width < first.height  # a few classes: upright


def test_many_classes_turn_the_page_sideways_and_then_carry_on(api: Api, course: Course) -> None:
    _hold_classes(api, course, 30)
    data = _sheet_pdf(api, course, api.sign_in(REP))
    first = PdfReader(io.BytesIO(data)).pages[0].mediabox
    assert first.width > first.height
    assert _pages(data) == 2
    assert "CSC401 (continued)" in _text(data)
    assert _text(data).count("CSC/2021/045") == 2  # the names are repeated


def test_only_reps_and_assistants_get_the_sheet(api: Api, course: Course) -> None:
    r = api.client.get(f"/courses/{course.id}/sheet.pdf", headers=api.sign_in(STUDENT))
    assert r.status_code == 403


def test_the_sheet_can_be_ordered_by_name(api: Api, course: Course) -> None:
    _set_department(api, course, "Computer Science")
    session, _ = _attend(api, course)
    r = api.client.get(f"/courses/{course.id}/sheet.pdf?order=name", headers=course.rep)
    assert r.status_code == 200, r.text
    page = _text(r.content)
    matrics = re.findall(r"CSC/2021/\d{3}", page)
    assert len(matrics) == 4
    assert matrics != sorted(matrics)  # names, not matric numbers, decide the order
    assert (
        api.client.get(
            f"/courses/{course.id}/sheet.pdf?order=height", headers=course.rep
        ).status_code
        == 422
    )
    for url in (f"/courses/{course.id}/register.pdf", f"/sessions/{session.id}/register.pdf"):
        assert api.client.get(f"{url}?order=name", headers=course.rep).status_code == 200


def _long_matric_student(api: Api) -> None:
    with api.engine.begin() as conn:
        conn.execute(
            text(
                "INSERT INTO users "
                "(id, email, matric_no, name, dept, entry_year, role, created_at) "
                "VALUES (gen_random_uuid(), 'long.csc2021999@student.oauife.edu.ng', "
                "'CSC/2021/00000000999', 'Oluwadamilare Adebayo-Ogunleye', 'CSC', 2021, "
                "'student', now())"
            )
        )


def _gap_after_matric(data: bytes, matric: str, name_start: str) -> float:
    """How far the name starts to the right of where the matric number ends, in points."""
    found: dict[str, tuple[float, float]] = {}

    def seen(t: str, cm: Any, tm: Any, font: Any, size: float) -> None:
        t = t.strip()
        if t and (t == matric or t.startswith(name_start)) and t not in found:
            x = tm[4] * cm[0] + cm[4]
            scale = (tm[0] * cm[0]) or 1.0
            found[t] = (x, size * scale)

    PdfReader(io.BytesIO(data)).pages[0].extract_text(visitor_text=seen)
    name = next(k for k in found if k.startswith(name_start))
    x, size = found[matric]
    pdf._register_fonts()
    return found[name][0] - (x + pdf.text_width(matric, size))


def test_a_long_matric_number_never_runs_into_the_name(api: Api, course: Course) -> None:
    _long_matric_student(api)
    _attend(api, course)
    data = _sheet_pdf(api, course, course.rep)
    assert "CSC/2021/00000000999" in _text(data)  # printed whole, not cut
    assert _gap_after_matric(data, "CSC/2021/00000000999", "Oluwadamilare") > 0
