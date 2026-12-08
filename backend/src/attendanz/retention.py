"""Deletes personal data that has passed its retention period (docs/data-inventory.md).

Not scheduled yet: Phase 5 adds a daily job. Run by hand with
`uv run python -m attendanz.retention`.
"""

from datetime import datetime, timedelta

from sqlalchemy import delete, or_, update
from sqlalchemy.orm import Session

from attendanz.models import Checkin, Selfie


def purge_checkin_metadata(db: Session, now: datetime, days: int) -> int:
    """Clear IP address and user agent on check-ins older than `days` (ADR 0007)."""
    result = db.execute(
        update(Checkin)
        .where(
            Checkin.received_at < now - timedelta(days=days),
            or_(Checkin.ip_address.is_not(None), Checkin.user_agent.is_not(None)),
        )
        .values(ip_address=None, user_agent=None)
    )
    db.commit()
    return int(result.rowcount)  # type: ignore[attr-defined]


def purge_selfies(db: Session, now: datetime, days: int) -> int:
    """Delete selfies nobody reviewed within `days` (ADR 0020). The check-in stays, still
    waiting for review."""
    result = db.execute(delete(Selfie).where(Selfie.created_at < now - timedelta(days=days)))
    db.commit()
    return int(result.rowcount)  # type: ignore[attr-defined]


if __name__ == "__main__":
    from sqlalchemy import create_engine
    from sqlalchemy.orm import sessionmaker

    from attendanz.clock import SystemClock
    from attendanz.config import get_settings

    settings = get_settings()
    engine = create_engine(str(settings.database_url))
    with sessionmaker(engine)() as session:
        n = purge_checkin_metadata(session, SystemClock().now(), settings.checkin_metadata_days)
        selfies = purge_selfies(session, SystemClock().now(), settings.selfie_days)
    print(f"cleared metadata on {n} check-ins; deleted {selfies} selfies")
