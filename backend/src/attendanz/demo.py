"""The demo class (ADR 0031): someone with no school email, such as a judge, gets a private
class of their own with made-up classmates, to try everything.

Walls: a demo class has the department code "DEMO", which no school email or matric number
can produce, so nobody joins it or leaves it by accident. Demo people are never added to a
real class, and a demo rep cannot add anyone by the real-class routes. Everything in a demo
class, the people included, is deleted after seven days.
"""

import logging
import secrets
import uuid
from datetime import datetime, timedelta

from sqlalchemy import delete, func, select
from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.orm import Session

from attendanz.crypto.secretbox import SecretBox
from attendanz.crypto.token import window_at
from attendanz.metrics import Event, count_event
from attendanz.models import (
    Checkin,
    CheckinStatus,
    ClassRole,
    ClassRoleRow,
    ClassSession,
    Course,
    Lecture,
    OtpCode,
    SchoolClass,
    Tier,
    User,
    UserRole,
)
from attendanz.timetable import today_wat

log = logging.getLogger(__name__)

DEPT = "DEMO"
FAKE_DOMAIN = "@demo.invalid"  # .invalid never receives mail
DAYS = 7
CLASSES_PER_HOUR = 30
PEOPLE_PER_CLASS = 6  # real people, the one who made it included
FREE_DAYS = 9  # short, so the payment notice shows
NAMES = (
    "Chioma Okafor",
    "Tunde Bakare",
    "Aisha Bello",
    "Emeka Nwosu",
    "Funke Adeyemi",
    "Ibrahim Sani",
    "Ngozi Eze",
    "Seyi Ojo",
    "Zainab Musa",
    "Femi Alade",
)
NEVER_ARRIVE = 2  # the last two classmates, so there is someone to mark by hand
# For a bigger demo class (scripts/demo_big_class.py): 30 x 30 made-up names.
FIRST_NAMES = (
    "Adaeze",
    "Bola",
    "Chidi",
    "Damilola",
    "Ebuka",
    "Folake",
    "Gbenga",
    "Halima",
    "Ifeanyi",
    "Jumoke",
    "Kelechi",
    "Lola",
    "Musa",
    "Nkechi",
    "Obinna",
    "Precious",
    "Rukayat",
    "Segun",
    "Temitope",
    "Uche",
    "Victoria",
    "Wale",
    "Yetunde",
    "Zara",
    "Amaka",
    "Babatunde",
    "Chinedu",
    "Dayo",
    "Efe",
    "Fatima",
)
LAST_NAMES = (
    "Abubakar",
    "Adebayo",
    "Agbaje",
    "Akpan",
    "Balogun",
    "Chukwu",
    "Danjuma",
    "Edet",
    "Ekwueme",
    "Fashola",
    "Garba",
    "Ibe",
    "Idowu",
    "Inyang",
    "Kalu",
    "Lawal",
    "Mohammed",
    "Nnamdi",
    "Obi",
    "Odukoya",
    "Ogunleye",
    "Okon",
    "Olawale",
    "Onyeka",
    "Oyelaran",
    "Salami",
    "Tijani",
    "Udoh",
    "Usman",
    "Yakubu",
)


class DemoError(Exception):
    """Why something is not possible in the demo, in words for the person."""


def is_demo(user: User) -> bool:
    return user.dept == DEPT


def extra_names(count: int) -> list[str]:
    """The first `count` made-up names for extra classmates, always the same ones in the same
    order, none repeated and none already among NAMES. Stepping by 37 (which shares no factor
    with 900) visits every first and last name pair once, so neighbours do not look alike."""
    total = len(FIRST_NAMES) * len(LAST_NAMES)
    taken = set(NAMES)
    out: list[str] = []
    for k in range(total):
        j = (k * 37) % total
        name = f"{FIRST_NAMES[j % len(FIRST_NAMES)]} {LAST_NAMES[j // len(FIRST_NAMES)]}"
        if name not in taken:
            out.append(name)
        if len(out) == count:
            return out
    raise DemoError(f"There are only {len(out)} made-up names.")


def add_classmates(db: Session, klass: SchoolClass, count: int, now: datetime) -> list[User]:
    """Make a demo class bigger: `count` more made-up classmates, there at the class's past
    meetings as often as the first ones. Refuses any class that is not a demo class, so it can
    never touch real students. Caller commits."""
    if klass.dept != DEPT:
        raise DemoError("This is only for the demo class.")
    if not 1 <= count <= 500:
        raise DemoError("Add between 1 and 500 classmates at a time.")
    number = klass.entry_year
    have = (
        db.scalar(
            select(func.count())
            .select_from(User)
            .where(User.dept == DEPT, User.entry_year == number, User.email.endswith(FAKE_DOMAIN))
        )
        or 0
    )
    already_extra = max(have - len(NAMES), 0)
    names = extra_names(already_extra + count)[already_extra:]
    fakes = [
        new_person(number, f"c{have + k}.{number}{FAKE_DOMAIN}", names[k], now, have + k + 1)
        for k in range(count)
    ]
    db.add_all(fakes)
    db.flush()
    meetings = db.scalars(
        select(ClassSession)
        .join(Course, Course.id == ClassSession.course_id)
        .where(Course.class_id == klass.id, ClassSession.started_at < klass.created_at)
        .order_by(ClassSession.started_at)
    ).all()
    for meeting, session in enumerate(meetings):
        for k, person in enumerate(fakes):
            place = have + 1 + k  # the class maker is 0, the first classmates 1 to `have`
            if (place + meeting) % 4 != 1:
                _present(
                    db,
                    session,
                    person,
                    session.started_at + timedelta(seconds=1 + (5 * place) % 580),
                )
    log.info("demo class made bigger class=%s added=%d", klass.id, count)
    return fakes


def add_past_meetings(
    db: Session, box: SecretBox, klass: SchoolClass, count: int, now: datetime
) -> list[ClassSession]:
    """Give a demo class a longer history: `count` more past meetings, every two days before
    its earliest one, with most of the class there and a different few missing each time.
    Only for demo classes. Caller commits."""
    if klass.dept != DEPT:
        raise DemoError("This is only for the demo class.")
    if not 1 <= count <= 30:
        raise DemoError("Add between 1 and 30 past meetings at a time.")
    course = db.scalar(select(Course).where(Course.class_id == klass.id).order_by(Course.code))
    if course is None:
        raise DemoError("The demo class has no course.")
    earliest = db.scalar(
        select(func.min(ClassSession.started_at)).where(ClassSession.course_id == course.id)
    )
    start = min(earliest or now, klass.created_at, now)
    people = list(
        db.scalars(
            select(User)
            .where(User.dept == DEPT, User.entry_year == klass.entry_year)
            .order_by(User.matric_no)
        )
    )
    made = []
    for k in range(count):
        at = start - timedelta(days=2 * (k + 1))
        session_id = uuid.uuid4()
        session = ClassSession(
            id=session_id,
            course_id=course.id,
            started_by=course.created_by,
            tier=Tier.OPEN,
            short_id=secrets.randbelow(2**32),
            secret_enc=box.seal(secrets.token_bytes(32), session_id.bytes),
            started_at=at,
            expires_at=at + timedelta(minutes=10),
            ended_at=at + timedelta(minutes=10),
        )
        db.add(session)
        db.flush()
        for i, person in enumerate(people):
            if (i + k) % 5 != 2:  # about four in five there
                _present(db, session, person, at + timedelta(seconds=1 + (5 * i) % 580))
        made.append(session)
    log.info("demo class given past meetings class=%s added=%d", klass.id, count)
    return made


def class_of_demo(db: Session, user: User) -> SchoolClass:
    klass = db.scalar(
        select(SchoolClass).where(
            SchoolClass.dept == DEPT, SchoolClass.entry_year == user.entry_year
        )
    )
    if not is_demo(user) or klass is None:
        raise DemoError("This is only for the demo class.")
    return klass


def new_person(number: int, email: str, name: str | None, now: datetime, matric: int) -> User:
    return User(
        email=email,
        name=name,
        role=UserRole.STUDENT,
        dept=DEPT,
        entry_year=number,
        matric_no=f"{DEPT}/{number}/{matric:03d}",
        trial_ends_at=now + timedelta(days=FREE_DAYS),
    )


def create_class(db: Session, box: SecretBox, user: User, now: datetime) -> SchoolClass:
    """A class for `user` (not yet flushed) with a course, a lecture today, made-up classmates
    and three past meetings, so the register has something in it. Caller commits."""
    made = db.scalar(
        select(func.count())
        .select_from(SchoolClass)
        .where(SchoolClass.dept == DEPT, SchoolClass.created_at > now - timedelta(hours=1))
    )
    if (made or 0) >= CLASSES_PER_HOUR:
        raise DemoError("The demo is busy. Try again in an hour.")
    number = 100_000 + secrets.randbelow(900_000_000)
    today = today_wat(now)
    klass = SchoolClass(
        dept=DEPT,
        entry_year=number,
        name="Demo class",
        department_name="Demonstration",
        semester_start=today - timedelta(days=60),
        semester_end=today + timedelta(days=60),
        created_at=now,
    )
    user.dept, user.entry_year = DEPT, number
    user.matric_no = f"{DEPT}/{number}/000"
    user.trial_ends_at = now + timedelta(days=FREE_DAYS)
    db.add_all([klass, user])
    fakes = [
        new_person(number, f"c{i}.{number}{FAKE_DOMAIN}", n, now, i + 1)
        for i, n in enumerate(NAMES)
    ]
    db.add_all(fakes)
    db.flush()
    course = Course(
        class_id=klass.id, code="DEM101", title="Introduction to Attendanz", created_by=user.id
    )
    db.add(course)
    db.flush()
    db.add(
        Lecture(
            course_id=course.id,
            extra=True,
            date=today,
            starts_at=now - timedelta(hours=1),
            ends_at=now + timedelta(hours=12),
            venue="Demo hall",
        )
    )
    # Past meetings: most were there, a different few missed each one.
    for meeting, days_ago in enumerate((7, 5, 2)):
        at = now - timedelta(days=days_ago)
        session_id = uuid.uuid4()
        session = ClassSession(
            id=session_id,
            course_id=course.id,
            started_by=user.id,
            tier=Tier.OPEN,
            short_id=secrets.randbelow(2**32),
            secret_enc=box.seal(secrets.token_bytes(32), session_id.bytes),
            started_at=at,
            expires_at=at + timedelta(minutes=10),
            ended_at=at + timedelta(minutes=10),
        )
        db.add(session)
        db.flush()
        present = [p for i, p in enumerate([user, *fakes]) if (i + meeting) % 4 != 1]
        for i, person in enumerate(present):
            _present(db, session, person, at + timedelta(seconds=5 * i))
    log.info("demo class created class=%s", klass.id)
    return klass


def _present(db: Session, session: ClassSession, person: User, at: datetime) -> None:
    db.execute(
        insert(Checkin)
        .values(
            id=uuid.uuid4(),
            session_id=session.id,
            user_id=person.id,
            device_id=None,
            window=window_at(at),
            client_timestamp_ms=int(at.timestamp() * 1000),
            received_at=at,
            signals=["ble"],
            proven_signals=["ble"],
            nonce=secrets.token_bytes(16),
            offline=False,
            flags=[],
            score=100,
            status=CheckinStatus.ACCEPTED,
        )
        .on_conflict_do_nothing(index_elements=[Checkin.session_id, Checkin.user_id])
    )


def classmates_arrive(db: Session, session: ClassSession, course: Course, now: datetime) -> None:
    """While a demo rep's session runs, the made-up classmates check in one by one. Does
    nothing for real classes. Caller commits."""
    klass = db.get(SchoolClass, course.class_id)
    if klass is None or klass.dept != DEPT or session.started_at < klass.created_at:
        return  # a real class, or one of the meetings made with the class
    until = min(now, session.closes_at())
    fakes = db.scalars(
        select(User)
        .where(
            User.dept == DEPT,
            User.entry_year == klass.entry_year,
            User.email.endswith(FAKE_DOMAIN),
        )
        .order_by(User.matric_no)
    ).all()
    for i, person in enumerate(fakes[:-NEVER_ARRIVE]):
        at = session.started_at + timedelta(seconds=4 + 3 * i)
        if at <= until:
            _present(db, session, person, at)


def set_rep(db: Session, klass: SchoolClass, user: User, rep: bool) -> None:
    """Be the class rep, or a student again. A demo class has one rep at most."""
    db.execute(
        delete(ClassRoleRow).where(
            ClassRoleRow.class_id == klass.id,
            (ClassRoleRow.user_id == user.id) | (ClassRoleRow.role == ClassRole.REP),
        )
    )
    if rep:
        db.add(ClassRoleRow(class_id=klass.id, user_id=user.id, role=ClassRole.REP))


def invite(db: Session, klass: SchoolClass, email: str, now: datetime) -> User:
    """Hold a place in this class for a second person; they join when they sign up."""
    if db.scalar(select(User.id).where(User.email == email)) is not None:
        raise DemoError("That email already has an account. Use another one.")
    people = db.scalar(
        select(func.count())
        .select_from(User)
        .where(
            User.dept == DEPT,
            User.entry_year == klass.entry_year,
            ~User.email.endswith(FAKE_DOMAIN),
        )
    )
    if (people or 0) >= PEOPLE_PER_CLASS:
        raise DemoError("The demo class is full.")
    person = new_person(klass.entry_year, email, None, now, 100 + (people or 0))
    db.add(person)
    return person


def purge(db: Session, now: datetime) -> int:
    """Delete demo classes made more than seven days ago, with everyone and everything in
    them. Caller commits."""
    old = db.scalars(
        select(SchoolClass).where(
            SchoolClass.dept == DEPT, SchoolClass.created_at < now - timedelta(days=DAYS)
        )
    ).all()
    for klass in old:
        # Sessions, check-ins and lectures go with the courses; roles with the class.
        db.execute(delete(Course).where(Course.class_id == klass.id))
        emails = db.scalars(
            select(User.email).where(User.dept == DEPT, User.entry_year == klass.entry_year)
        ).all()
        db.execute(delete(OtpCode).where(OtpCode.email.in_(emails)))
        db.execute(delete(User).where(User.dept == DEPT, User.entry_year == klass.entry_year))
        db.delete(klass)
    count_event(db, Event.DEMO_CLASS_DELETED, len(old), now=now)
    return len(old)
