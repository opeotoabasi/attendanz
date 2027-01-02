"""Ordering the register by name as well as by matric number."""

from attendanz.models import User
from attendanz.register import sort_students


def _user(name: str | None, matric: str | None, email: str) -> User:
    return User(email=email, name=name, matric_no=matric)


def _emails(users: list[User]) -> list[str]:
    return [u.email for u in users]


def test_matric_order_is_the_default() -> None:
    a = _user("Zainab", "CSC/2021/001", "a@x")
    b = _user("Ade", "CSC/2021/002", "b@x")
    c = _user("Bello", "CSC/2021/003", "c@x")
    students = [c, a, b]
    sort_students(students)
    assert _emails(students) == ["a@x", "b@x", "c@x"]


def test_name_order_ignores_capitals_and_accents() -> None:
    ola = _user("Ọlámidé", "CSC/2021/010", "ola@x")
    ade = _user("ade", "CSC/2021/020", "ade@x")
    emeka = _user("Émeka", "CSC/2021/030", "emeka@x")
    zed = _user("Zed", "CSC/2021/040", "zed@x")
    students = [zed, ola, emeka, ade]
    sort_students(students, "name")
    # ade, Émeka, Ọlámidé, Zed: e sits between a and o, and capitals do not matter.
    assert _emails(students) == ["ade@x", "emeka@x", "ola@x", "zed@x"]


def test_students_with_no_name_come_last_in_matric_order() -> None:
    named = _user("Bello", "CSC/2021/050", "bello@x")
    blank = _user("   ", "CSC/2021/002", "blank@x")
    none_b = _user(None, "CSC/2021/001", "none@x")
    students = [blank, named, none_b]
    sort_students(students, "name")
    assert _emails(students) == ["bello@x", "none@x", "blank@x"]


def test_the_same_name_falls_back_to_matric_number() -> None:
    second = _user("Ade Bello", "CSC/2021/090", "second@x")
    first = _user("Ade Bello", "CSC/2021/011", "first@x")
    students = [second, first]
    sort_students(students, "name")
    assert _emails(students) == ["first@x", "second@x"]
