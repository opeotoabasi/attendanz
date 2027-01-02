"""Printed attendance registers (PDF), made on request and never stored.

One class meeting gets a sheet: school, department, class, course, date and place, the
students present, those still to be confirmed, totals and a line for the lecturer to sign.
A whole course gets a summary of each student's attendance, and optionally every sheet.
Text is set in Noto Sans (SIL Open Font License, src/attendanz/fonts) so Yoruba names with
dots under the vowels print correctly.
"""

import io
from datetime import date, datetime
from pathlib import Path

from reportlab.lib import colors
from reportlab.lib.enums import TA_CENTER
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle
from reportlab.lib.units import mm
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.pdfgen.canvas import Canvas
from reportlab.platypus import (
    Paragraph,
    SimpleDocTemplate,
    Table,
    TableStyle,
)
from reportlab.platypus.flowables import Flowable, KeepTogether, PageBreak, Spacer
from sqlalchemy.orm import Session

from attendanz.models import ClassSession, Course, Lecture, SchoolClass, User
from attendanz.register import Entry, Order, held_sessions, register, session_entries, state_of
from attendanz.timetable import WAT

_FONTS = Path(__file__).parent / "fonts"
REGULAR, BOLD = "NotoSans", "NotoSans-Bold"
# The app's colours: ink, one orange, paper.
INK = colors.HexColor("#15151A")
ORANGE = colors.HexColor("#F05A22")
GREY = colors.HexColor("#5E5E66")
RULE = colors.HexColor("#DEDCD4")
BAND = colors.HexColor("#F0EFEA")

_fonts_ready = False


def _register_fonts() -> None:
    global _fonts_ready
    if _fonts_ready:
        return
    pdfmetrics.registerFont(TTFont(REGULAR, str(_FONTS / "NotoSans-Regular.ttf")))
    pdfmetrics.registerFont(TTFont(BOLD, str(_FONTS / "NotoSans-Bold.ttf")))
    pdfmetrics.registerFontFamily(
        REGULAR, normal=REGULAR, bold=BOLD, italic=REGULAR, boldItalic=BOLD
    )
    _fonts_ready = True


def _styles() -> dict[str, ParagraphStyle]:
    base = ParagraphStyle("base", fontName=REGULAR, fontSize=9.5, leading=13, textColor=INK)
    return {
        "school": ParagraphStyle(
            "school", base, fontName=BOLD, fontSize=16, leading=20, alignment=TA_CENTER
        ),
        "dept": ParagraphStyle(
            "dept", base, fontSize=11, leading=15, alignment=TA_CENTER, textColor=GREY
        ),
        "title": ParagraphStyle(
            "title", base, fontName=BOLD, fontSize=13, leading=17, spaceBefore=8
        ),
        "h2": ParagraphStyle(
            "h2", base, fontName=BOLD, fontSize=11, leading=14, spaceBefore=12, spaceAfter=4
        ),
        "cell": ParagraphStyle("cell", base, fontSize=9, leading=11.5),
        "head": ParagraphStyle(
            "head", base, fontName=BOLD, fontSize=9, leading=11.5, textColor=colors.white
        ),
        "note": ParagraphStyle("note", base, fontSize=8.5, leading=11, textColor=GREY),
    }


def _esc(text: str) -> str:
    """Names are typed by students: they must not be read as markup."""
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")


class _Numbered(Canvas):
    """A canvas that knows the page count, to print "Page 2 of 5"."""

    footer = ""

    def __init__(self, *args: object, **kwargs: object) -> None:
        super().__init__(*args, **kwargs)
        self._saved: list[dict[str, object]] = []

    def showPage(self) -> None:
        self._saved.append(dict(self.__dict__))
        self._startPage()

    def save(self) -> None:
        total = len(self._saved)
        for state in self._saved:
            self.__dict__.update(state)
            self._draw_footer(total)
            super().showPage()
        super().save()

    def _draw_footer(self, total: int) -> None:
        self.setFont(REGULAR, 8)
        self.setFillColor(GREY)
        self.setStrokeColor(RULE)
        w, _ = self._pagesize
        self.line(18 * mm, 15 * mm, w - 18 * mm, 15 * mm)
        self.drawString(18 * mm, 10.5 * mm, self.footer)
        self.drawRightString(w - 18 * mm, 10.5 * mm, f"Page {self._pageNumber} of {total}")


def _long(d: datetime) -> str:
    local = d.astimezone(WAT)
    return f"{local:%A} {local.day} {local:%B %Y}"


def _clock(d: datetime) -> str:
    return f"{d.astimezone(WAT):%H:%M}"


def _heading(klass: SchoolClass, course: Course, school: str) -> list[Flowable]:
    st = _styles()
    dept = klass.department_name or klass.dept
    return [
        Paragraph(_esc(school), st["school"]),
        Paragraph(
            _esc(f"Department of {dept}" if klass.department_name else f"Department: {dept}"),
            st["dept"],
        ),
        Spacer(1, 6),
        Paragraph(_esc(f"{course.code}: {course.title}"), st["title"]),
        Paragraph(_esc(f"Class: {klass.name}"), st["cell"]),
    ]


_PAD = 6 * mm  # a cell's left and right padding (6 pt each) with room to spare


def text_width(text: str, size: float) -> float:
    """The width of text in the regular font at this size, in points."""
    return float(pdfmetrics.stringWidth(text, REGULAR, size))


def matric_width(matrics: list[str], size: float, usual: float, most: float) -> float:
    """How wide the matric column must be so the longest matric number on the sheet fits on one
    line: never narrower than usual, never wider than most (beyond that the text shrinks)."""
    need = max([text_width(m, size) for m in matrics if m], default=0.0)
    return min(max(usual, need + _PAD), most)


def matric_size(matric: str, width: float, size: float, smallest: float = 6.0) -> float:
    """The font size that fits a matric number in its column, from size down to smallest."""
    room = width - _PAD
    wide = text_width(matric, size)
    if wide <= room:
        return size
    return max(smallest, size * room / wide)


def _table(rows: list[list[str]], widths: list[float], right_from: int | None = None) -> Table:
    st = _styles()
    head = [Paragraph(_esc(h), st["head"]) for h in rows[0]]
    body = [[Paragraph(_esc(c), st["cell"]) for c in r] for r in rows[1:]]
    t = Table([head, *body], colWidths=widths, repeatRows=1)
    style = [
        ("BACKGROUND", (0, 0), (-1, 0), INK),
        ("LINEBELOW", (0, 0), (-1, 0), 1.5, ORANGE),
        ("VALIGN", (0, 0), (-1, -1), "MIDDLE"),
        ("LINEBELOW", (0, 1), (-1, -1), 0.4, RULE),
        ("TOPPADDING", (0, 0), (-1, -1), 4),
        ("BOTTOMPADDING", (0, 0), (-1, -1), 4),
        ("ROWBACKGROUNDS", (0, 1), (-1, -1), [colors.white, BAND]),
    ]
    if right_from is not None:
        style.append(("ALIGN", (right_from, 0), (-1, -1), "RIGHT"))
    t.setStyle(TableStyle(style))
    return t


def _when(db: Session, session: ClassSession) -> tuple[str, str | None]:
    """ "Thursday 10 December 2026, 10:00 to 12:00" and the venue, for a session."""
    lecture = db.get(Lecture, session.lecture_id) if session.lecture_id else None
    if lecture is not None:
        return (
            f"{_long(lecture.starts_at)}, {_clock(lecture.starts_at)} to {_clock(lecture.ends_at)}",
            lecture.venue,
        )
    end = session.ended_at or session.expires_at
    return f"{_long(session.started_at)}, {_clock(session.started_at)} to {_clock(end)}", None


def _signature() -> Table:
    sign = Table(
        [["Lecturer:", "", "Signature:", "", "Date:", ""]],
        colWidths=[20 * mm, 50 * mm, 22 * mm, 40 * mm, 12 * mm, 28 * mm],
    )
    sign.setStyle(
        TableStyle(
            [
                ("FONTNAME", (0, 0), (-1, -1), REGULAR),
                ("FONTSIZE", (0, 0), (-1, -1), 9),
                ("LINEBELOW", (1, 0), (1, 0), 0.5, INK),
                ("LINEBELOW", (3, 0), (3, 0), 0.5, INK),
                ("LINEBELOW", (5, 0), (5, 0), 0.5, INK),
                ("TOPPADDING", (0, 0), (-1, -1), 14),
            ]
        )
    )
    return sign


def _sheet(
    db: Session,
    course: Course,
    klass: SchoolClass,
    session: ClassSession,
    school: str,
    absent: bool,
    order: Order = "matric",
) -> list[Flowable]:
    st = _styles()
    entries = session_entries(db, course, session, order)
    present = [e for e in entries if e.state == "present"]
    review = [e for e in entries if e.state == "to_review"]
    refused = [e for e in entries if e.state == "not_accepted"]
    away = [e for e in entries if e.state == "absent"]
    when, venue = _when(db, session)
    story = _heading(klass, course, school)
    story.append(Paragraph(_esc(f"Date: {when}"), st["cell"]))
    if venue:
        story.append(Paragraph(_esc(f"Venue: {venue}"), st["cell"]))
    story += [Paragraph(f"Present ({len(present)})", st["h2"])]

    def line(i: int, e: Entry) -> list[str]:
        c = e.checkin
        assert c is not None  # noqa: S101 (only students with a check-in are listed)
        return [str(i), e.user.matric_no or "", e.user.name or e.user.email, _clock(c.received_at)]

    matric = matric_width([e.user.matric_no or "" for e in entries], 9, 38 * mm, 62 * mm)
    widths = [12 * mm, matric, 132 * mm - matric, 28 * mm]
    if present:
        story.append(
            _table(
                [
                    ["S/N", "Matric no.", "Name", "Time"],
                    *[line(i, e) for i, e in enumerate(present, 1)],
                ],
                widths,
                3,
            )
        )
    else:
        story.append(Paragraph("Nobody has been accepted yet.", st["note"]))
    if review:
        story += [
            Paragraph(f"Waiting to be confirmed ({len(review)})", st["h2"]),
            Paragraph(
                "These check-ins are with the class rep for review and are not yet counted.",
                st["note"],
            ),
            _table(
                [
                    ["S/N", "Matric no.", "Name", "Time"],
                    *[line(i, e) for i, e in enumerate(review, 1)],
                ],
                widths,
                3,
            ),
        ]
    if absent and away:
        rows = [
            ["S/N", "Matric no.", "Name"],
            *[
                [str(i), e.user.matric_no or "", e.user.name or e.user.email]
                for i, e in enumerate(away, 1)
            ],
        ]
        story += [
            Paragraph(f"Absent ({len(away)})", st["h2"]),
            _table(rows, [12 * mm, matric, 160 * mm - matric]),
        ]
    total = len(entries)
    summary = f"Present {len(present)} of {total}"
    summary += f"  ·  waiting to be confirmed {len(review)}" if review else ""
    summary += f"  ·  not accepted {len(refused)}" if refused else ""
    summary += f"  ·  absent {len(away)}"
    story += [
        Spacer(1, 10),
        KeepTogether(
            [
                Paragraph(summary, ParagraphStyle("sum", st["cell"], fontName=BOLD)),
                Spacer(1, 6),
                _signature(),
            ]
        ),
    ]
    return story


def _build(
    story: list[Flowable],
    title: str,
    footer: str,
    pagesize: tuple[float, float] = A4,
    margin: float = 18 * mm,
) -> bytes:
    _register_fonts()
    buf = io.BytesIO()

    class Canvas_(_Numbered):
        pass

    Canvas_.footer = footer
    doc = SimpleDocTemplate(
        buf,
        pagesize=pagesize,
        leftMargin=margin,
        rightMargin=margin,
        topMargin=16 * mm,
        bottomMargin=22 * mm,
        title=title,
        author="Attendanz",
        subject="Attendance register",
    )
    doc.build(story, canvasmaker=Canvas_)
    return buf.getvalue()


def _footer(user: User, now: datetime) -> str:
    when = f"{now.astimezone(WAT):%d %B %Y at %H:%M}"
    return f"Printed by {user.name or user.email} on {when} (Nigerian time)"


def session_pdf(
    db: Session,
    course: Course,
    klass: SchoolClass,
    session: ClassSession,
    *,
    school: str,
    printed_by: User,
    now: datetime,
    absent: bool = False,
    order: Order = "matric",
) -> bytes:
    _register_fonts()
    story = _sheet(db, course, klass, session, school, absent, order)
    return _build(story, f"{course.code} attendance", _footer(printed_by, now))


def course_pdf(
    db: Session,
    course: Course,
    klass: SchoolClass,
    *,
    school: str,
    printed_by: User,
    now: datetime,
    start: date | None = None,
    end: date | None = None,
    detail: bool = False,
    absent: bool = False,
    order: Order = "matric",
) -> bytes:
    """Each student's attendance over the course's sessions in [start, end] (Nigerian dates)."""
    _register_fonts()
    st = _styles()
    sessions = [
        s
        for s in held_sessions(db, course)
        if (start is None or s.started_at.astimezone(WAT).date() >= start)
        and (end is None or s.started_at.astimezone(WAT).date() <= end)
    ]
    students, checkins = register(db, course, sessions, order)
    story = _heading(klass, course, school)
    if sessions:
        first, last = sessions[0].started_at, sessions[-1].started_at
        period = f"{_long(first)}" if len(sessions) == 1 else f"{_long(first)} to {_long(last)}"
        count = "1 class" if len(sessions) == 1 else f"{len(sessions)} classes"
        story.append(Paragraph(_esc(f"Period: {period} ({count})"), st["cell"]))
    story.append(Paragraph("Attendance summary", st["h2"]))
    if not sessions:
        story.append(Paragraph("No attendance was taken in this period.", st["note"]))
    else:
        rows = [["S/N", "Matric no.", "Name", "Present", "Of", "%"]]
        for i, u in enumerate(students, 1):
            states = [state_of(checkins.get((s.id, u.id))) for s in sessions]
            n = states.count("present")
            rows.append(
                [
                    str(i),
                    u.matric_no or "",
                    u.name or u.email,
                    str(n),
                    str(len(sessions)),
                    f"{round(100 * n / len(sessions))}%",
                ]
            )
        matric = matric_width([u.matric_no or "" for u in students], 9, 36 * mm, 56 * mm)
        widths = [12 * mm, matric, 106 * mm - matric, 22 * mm, 14 * mm, 18 * mm]
        story.append(_table(rows, widths, 3))
        story.append(
            Paragraph(
                "Only accepted check-ins count as present. Those still waiting for review do not.",
                st["note"],
            )
        )
    if detail:
        for s in sessions:
            story += [PageBreak(), *_sheet(db, course, klass, s, school, absent, order)]
    return _build(story, f"{course.code} attendance summary", _footer(printed_by, now))


# --- the one-sheet course register: a column for every class, a tick where they were there ---

TICK = "tick"  # drawn as two strokes: not every PDF reader has a font with a tick in it
_MARGIN = 12 * mm
_NUMBER, _MATRIC, _NAME, _TOTAL, _PERCENT = 9 * mm, 31 * mm, 58 * mm, 11 * mm, 12 * mm
_DAY = 7.5 * mm  # the narrowest a date column may be
# Up to this many classes fit on an upright page; more turn the page sideways.
PORTRAIT_CLASSES = int((A4[0] - 2 * _MARGIN - _NUMBER - _MATRIC - _NAME - _TOTAL - _PERCENT) / _DAY)
LANDSCAPE_CLASSES = int(
    (A4[1] - 2 * _MARGIN - _NUMBER - _MATRIC - _NAME - _TOTAL - _PERCENT) / _DAY
)


def _day_labels(sessions: list[ClassSession]) -> list[str]:
    """ "3" over "Dec"; the time too when two classes fell on one day."""
    days = [s.started_at.astimezone(WAT).date() for s in sessions]
    labels = []
    for s, day in zip(sessions, days, strict=True):
        label = f"{day.day}\n{day:%b}"
        if days.count(day) > 1:
            label += f"\n{_clock(s.started_at)}"
        labels.append(label)
    return labels


class _Tick(Flowable):
    def __init__(self) -> None:
        super().__init__()  # which sets the size to nothing: set ours after it
        self.width = self.height = 3.2 * mm  # type: ignore[assignment]  # stubs say int

    def wrap(self, *_: float) -> tuple[float, float]:
        return self.width, self.height

    def draw(self) -> None:
        c, w, h = self.canv, self.width, self.height
        c.setStrokeColor(INK)
        c.setLineWidth(1.4)
        c.setLineCap(1)
        c.setLineJoin(1)
        path = c.beginPath()
        path.moveTo(0.08 * w, 0.48 * h)
        path.lineTo(0.38 * w, 0.16 * h)
        path.lineTo(0.95 * w, 0.88 * h)
        c.drawPath(path)


def _grid(
    rows: list[list[str]],
    widths: list[float],
    first_day: int,
    days: int,
    small: dict[int, float] | None = None,
) -> Table:
    """small: row number -> a smaller font size for that row's matric number, so it fits."""
    last_day = first_day + days - 1
    cells: list[list[object]] = [list(rows[0])]
    for row in rows[1:]:
        cells.append(
            [_Tick() if first_day <= c <= last_day and v == TICK else v for c, v in enumerate(row)]
        )
    t = Table(cells, colWidths=widths, repeatRows=1)
    style = [
        ("FONTNAME", (0, 0), (-1, -1), REGULAR),
        ("FONTSIZE", (0, 0), (-1, -1), 8.5),
        ("FONTNAME", (0, 0), (-1, 0), BOLD),
        ("FONTSIZE", (0, 0), (-1, 0), 7.5),
        ("LEADING", (0, 0), (-1, 0), 9),
        ("TEXTCOLOR", (0, 0), (-1, -1), INK),
        ("TEXTCOLOR", (0, 0), (-1, 0), colors.white),
        ("BACKGROUND", (0, 0), (-1, 0), INK),
        ("LINEBELOW", (0, 0), (-1, 0), 1.5, ORANGE),
        ("VALIGN", (0, 0), (-1, -1), "MIDDLE"),
        ("GRID", (0, 1), (-1, -1), 0.4, RULE),
        ("ROWBACKGROUNDS", (0, 1), (-1, -1), [colors.white, BAND]),
        ("ALIGN", (first_day, 0), (-1, -1), "CENTER"),
    ]
    style += [("FONTSIZE", (1, r), (1, r), size) for r, size in (small or {}).items()]
    t.setStyle(TableStyle(style))
    return t


def _fit(text: str, width: float) -> str:
    """Cut a long name so it stays inside its column."""
    if pdfmetrics.stringWidth(text, REGULAR, 8.5) <= width - 3 * mm:
        return text
    while text and pdfmetrics.stringWidth(text + "…", REGULAR, 8.5) > width - 3 * mm:
        text = text[:-1]
    return text + "…"


def course_sheet_pdf(
    db: Session,
    course: Course,
    klass: SchoolClass,
    *,
    school: str,
    printed_by: User,
    now: datetime,
    start: date | None = None,
    end: date | None = None,
    order: Order = "matric",
) -> bytes:
    """Everyone on the course, one column a class, ticked where present.
    More classes than one page holds carry on over further pages with the names repeated."""
    _register_fonts()
    st = _styles()
    sessions = [
        s
        for s in held_sessions(db, course)
        if (start is None or s.started_at.astimezone(WAT).date() >= start)
        and (end is None or s.started_at.astimezone(WAT).date() <= end)
    ]
    students, checkins = register(db, course, sessions, order)
    pagesize = A4 if len(sessions) <= PORTRAIT_CLASSES else (A4[1], A4[0])
    per_page = PORTRAIT_CLASSES if pagesize == A4 else LANDSCAPE_CLASSES

    story = _heading(klass, course, school)
    title = f"Attendance sheet  ·  {len(students)} students  ·  "
    title += "1 class" if len(sessions) == 1 else f"{len(sessions)} classes"
    story.append(Paragraph(_esc(title), st["h2"]))
    if not sessions:
        story.append(Paragraph("No attendance was taken in this period.", st["note"]))
        return _build(story, f"{course.code} attendance sheet", _footer(printed_by, now))

    labels = _day_labels(sessions)
    states = {u.id: [state_of(checkins.get((s.id, u.id))) for s in sessions] for u in students}
    # The matric column grows to fit the longest matric number; the name column gives up the room.
    matric = matric_width([u.matric_no or "" for u in students], 8.5, _MATRIC, 50 * mm)
    name = _MATRIC + _NAME - matric
    small = {
        i: size
        for i, u in enumerate(students, 1)
        if (size := matric_size(u.matric_no or "", matric, 8.5)) < 8.5
    }
    mark = {"present": TICK, "to_review": "?"}
    for at in range(0, len(sessions), per_page):
        days = labels[at : at + per_page]
        last = at + per_page >= len(sessions)
        head = ["S/N", "Matric no.", "Name", *days, *(["Total", "%"] if last else [])]
        widths = [_NUMBER, matric, name, *[_DAY] * len(days)]
        widths += [_TOTAL, _PERCENT] if last else []
        rows = [head]
        for i, u in enumerate(students, 1):
            row = [str(i), u.matric_no or "", _fit(u.name or u.email, name)]
            row += [mark.get(x, "") for x in states[u.id][at : at + per_page]]
            if last:
                n = states[u.id].count("present")
                row += [str(n), f"{round(100 * n / len(sessions))}%"]
            rows.append(row)
        if at:
            story += [PageBreak(), Paragraph(_esc(f"{course.code} (continued)"), st["h2"])]
        story.append(_grid(rows, widths, 3, len(days), small))
    story += [
        Spacer(1, 8),
        KeepTogether(
            [
                Paragraph(
                    "Ticked: present  ·  blank: absent  ·  ?: waiting for review, not counted",
                    st["note"],
                ),
                _signature(),
            ]
        ),
    ]
    return _build(
        story, f"{course.code} attendance sheet", _footer(printed_by, now), pagesize, _MARGIN
    )
