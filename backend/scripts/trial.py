"""Admin: see or change when someone's free months end (ADR 0030). Useful for a demo.

    uv run python scripts/trial.py show a.bello.csc2021045@student.oauife.edu.ng
    uv run python scripts/trial.py end a.bello.csc2021045@student.oauife.edu.ng    # ends now
    uv run python scripts/trial.py days 10 a.bello...                             # 10 days left

Payments are not touched. Uses the database in ATTENDANZ_DATABASE_URL (backend/.env).
"""

import argparse
from datetime import UTC, datetime, timedelta

from sqlalchemy import create_engine, select
from sqlalchemy.orm import Session

from attendanz import billing
from attendanz.config import get_settings
from attendanz.models import User


def main() -> None:
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawTextHelpFormatter
    )
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("show").add_argument("email")
    sub.add_parser("end").add_argument("email")
    days = sub.add_parser("days")
    days.add_argument("days", type=float)
    days.add_argument("email")
    args = parser.parse_args()

    engine = create_engine(str(get_settings().database_url))
    now = datetime.now(UTC)
    with Session(engine) as db:
        user = db.scalar(select(User).where(User.email == args.email.strip().lower()))
        if user is None:
            raise SystemExit("no account with that email")
        if args.command == "end":
            user.trial_ends_at = now
        elif args.command == "days":
            user.trial_ends_at = now + timedelta(days=args.days)
        db.commit()
        state = billing.plan_state(db, user, now)
        print(f"free months end {user.trial_ends_at:%Y-%m-%d %H:%M} UTC; now: {state.state}")


if __name__ == "__main__":
    main()
