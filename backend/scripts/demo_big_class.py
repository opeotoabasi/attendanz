"""Admin: make a demo class bigger, to see how the app feels with a full class (ADR 0031).

    uv run python scripts/demo_big_class.py someone@example.com          # adds 100
    uv run python scripts/demo_big_class.py someone@example.com --count 40

The email is the one that started the demo class ("Try the demo class" in the app). Made-up
classmates are added to that class only, with matric numbers, and marked present at its past
meetings like the first ones. It refuses anyone who is not in a demo class, so real classes are
never touched. Everything goes when the demo class is deleted, 7 days after it was made.

Uses the database in ATTENDANZ_DATABASE_URL (backend/.env).
"""

import argparse
import sys
from datetime import UTC, datetime

from sqlalchemy import create_engine, func, select
from sqlalchemy.orm import Session

from attendanz import demo
from attendanz.config import get_settings
from attendanz.models import User


def main() -> int:
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    parser.add_argument("email", help="the email that started the demo class")
    parser.add_argument("--count", type=int, default=100, help="how many to add (1 to 500)")
    args = parser.parse_args()
    engine = create_engine(str(get_settings().database_url))
    with Session(engine) as db:
        user = db.scalar(select(User).where(func.lower(User.email) == args.email.strip().lower()))
        if user is None:
            print("No account with that email.", file=sys.stderr)
            return 1
        try:
            klass = demo.class_of_demo(db, user)
            added = demo.add_classmates(db, klass, args.count, datetime.now(UTC))
        except demo.DemoError as e:
            print(e, file=sys.stderr)
            return 1
        db.commit()
        print(f"Added {len(added)} made-up classmates to the demo class.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
