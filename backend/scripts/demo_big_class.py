"""Admin: make a demo class bigger, to see how the app feels with a full class (ADR 0031).

    uv run python scripts/demo_big_class.py someone@example.com          # adds 100
    uv run python scripts/demo_big_class.py someone@example.com --count 40
    uv run python scripts/demo_big_class.py someone@example.com --count 100 --past 7

The email is the one that started the demo class ("Try the demo class" in the app). Made-up
classmates are added to that class only, with matric numbers, and marked present at its past
meetings like the first ones. --past adds older meetings, every two days back, with most of the
class there. It refuses anyone who is not in a demo class, so real classes are
never touched. Everything goes when the demo class is deleted, 7 days after it was made.

Uses the database in ATTENDANZ_DATABASE_URL (backend/.env).
"""

import argparse
import os
import sys
from datetime import UTC, datetime

from sqlalchemy import create_engine, func, select
from sqlalchemy.orm import Session

from attendanz import demo
from attendanz.config import get_settings
from attendanz.crypto.secretbox import SecretBox
from attendanz.models import User


def main() -> int:
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    parser.add_argument("email", help="the email that started the demo class")
    parser.add_argument("--count", type=int, default=100, help="classmates to add (0 to 500)")
    parser.add_argument("--past", type=int, default=0, help="older meetings to add (0 to 30)")
    args = parser.parse_args()
    engine = create_engine(str(get_settings().database_url))
    with Session(engine) as db:
        user = db.scalar(select(User).where(func.lower(User.email) == args.email.strip().lower()))
        if user is None:
            print("No account with that email.", file=sys.stderr)
            return 1
        now = datetime.now(UTC)
        try:
            klass = demo.class_of_demo(db, user)
            added = demo.add_classmates(db, klass, args.count, now) if args.count else []
            # These meetings are over, so their secrets are never needed again: a throwaway
            # key keeps the server's real key out of this script.
            box = SecretBox(os.urandom(32))
            past = demo.add_past_meetings(db, box, klass, args.past, now) if args.past else []
        except demo.DemoError as e:
            print(e, file=sys.stderr)
            return 1
        db.commit()
        print(f"Added {len(added)} made-up classmates and {len(past)} past meetings.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
