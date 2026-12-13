"""Admin: issue class rep codes and see who runs each class (ADR 0013).

    uv run python scripts/rep_codes.py issue EEG/2025 CSC/2024 ...
    uv run python scripts/rep_codes.py issue --file classes.txt      # one DEPT/YEAR per line
    uv run python scripts/rep_codes.py list
    uv run python scripts/rep_codes.py remove EEG/2025      # someone who is not the rep

`issue` prints CSV (class, code, expires). Keep it private, for example in a sheet only you
can open, and send each rep their own code. Do not commit it: files named rep-codes*.csv
are ignored by git. Issuing again for a class cancels its unused older code; the new rep
takes over from the old one when they use it.

Uses the database in ATTENDANZ_DATABASE_URL (backend/.env).
"""

import argparse
import csv
import sys
from datetime import UTC, datetime, timedelta, timezone
from pathlib import Path

from sqlalchemy import create_engine, select
from sqlalchemy.orm import Session

from attendanz import rep_codes
from attendanz.config import get_settings
from attendanz.models import ClassRole, ClassRoleRow, RepCode, SchoolClass, User

WAT = timezone(timedelta(hours=1), "WAT")


def _issue(db: Session, classes: list[str]) -> None:
    settings = get_settings()
    now = datetime.now(UTC)
    parsed = [rep_codes.parse_class(c) for c in classes]  # fail before issuing any
    out = csv.writer(sys.stdout)
    out.writerow(["class", "code", "expires"])
    for dept, year in parsed:
        code = rep_codes.issue(db, settings, now, dept, year)
        expires = (now + timedelta(days=rep_codes.CODE_DAYS)).astimezone(WAT)
        out.writerow([f"{dept}/{year}", code, expires.strftime("%Y-%m-%d")])
    db.commit()


def _list(db: Session) -> None:
    now = datetime.now(UTC)
    for klass in db.scalars(select(SchoolClass).order_by(SchoolClass.dept, SchoolClass.entry_year)):
        people = db.execute(
            select(User, ClassRoleRow.role)
            .join(ClassRoleRow, ClassRoleRow.user_id == User.id)
            .where(ClassRoleRow.class_id == klass.id)
        ).all()
        rep = next((u.email for u, r in people if r is ClassRole.REP), "none")
        assistants = sum(1 for _, r in people if r is ClassRole.ASSISTANT)
        print(
            f"{klass.dept}/{klass.entry_year}  {klass.name!r}  rep={rep}  assistants={assistants}"
        )
    pending = db.scalars(
        select(RepCode)
        .where(RepCode.used_at.is_(None), RepCode.revoked_at.is_(None), RepCode.expires_at > now)
        .order_by(RepCode.dept, RepCode.entry_year)
    ).all()
    for c in pending:
        print(
            f"unused code: {c.dept}/{c.entry_year} expires {c.expires_at.astimezone(WAT):%Y-%m-%d}"
        )


def _remove(db: Session, text: str) -> None:
    """Take away a class's rep, e.g. someone who claimed to be and is not (ADR 0028)."""
    dept, year = rep_codes.parse_class(text)
    row = db.scalar(
        select(ClassRoleRow)
        .join(SchoolClass, SchoolClass.id == ClassRoleRow.class_id)
        .where(
            SchoolClass.dept == dept,
            SchoolClass.entry_year == year,
            ClassRoleRow.role == ClassRole.REP,
        )
    )
    if row is None:
        print(f"{dept}/{year} has no rep")
        return
    rep = db.get(User, row.user_id)
    db.delete(row)
    db.commit()
    print(f"removed {rep.email if rep else row.user_id} as rep of {dept}/{year}")
    print("Check the assistants too (list), and issue a code to the real rep.")


def main() -> None:
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawTextHelpFormatter
    )
    sub = parser.add_subparsers(dest="command", required=True)
    issue = sub.add_parser("issue", help="issue a code per class")
    issue.add_argument("classes", nargs="*", metavar="DEPT/YEAR")
    issue.add_argument("--file", type=Path, help="a file with one DEPT/YEAR per line")
    sub.add_parser("list", help="classes, their reps, and unused codes")
    remove = sub.add_parser("remove", help="take away a class's rep")
    remove.add_argument("cls", metavar="DEPT/YEAR")
    args = parser.parse_args()

    engine = create_engine(str(get_settings().database_url))
    with Session(engine) as db:
        if args.command == "issue":
            classes = list(args.classes)
            if args.file:
                lines = args.file.read_text().splitlines()
                classes += [ln.strip() for ln in lines if ln.strip() and not ln.startswith("#")]
            if not classes:
                parser.error("name at least one class, e.g. EEG/2025")
            try:
                _issue(db, classes)
            except ValueError as exc:
                parser.error(str(exc))
        elif args.command == "remove":
            _remove(db, args.cls)
        else:
            _list(db)


if __name__ == "__main__":
    main()
