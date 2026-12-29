"""Deletes personal data that has passed its retention period (docs/data-inventory.md).

Not scheduled yet: Phase 5 adds a daily job. Run by hand with
`uv run python -m attendanz.retention`.
"""

from datetime import datetime, timedelta

from sqlalchemy import delete, exists, or_, select, update
from sqlalchemy.orm import Session

from attendanz import demo
from attendanz.metrics import Event, count_event, prune_request_stats
from attendanz.models import Checkin, JoinRequest, Selfie, User

JOIN_REQUEST_DAYS = 30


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
    cleared = int(result.rowcount)  # type: ignore[attr-defined]
    count_event(db, Event.CHECKIN_METADATA_CLEARED, cleared, now=now)
    db.commit()
    return cleared


def purge_selfies(db: Session, now: datetime, days: int) -> int:
    """Delete selfies nobody reviewed within `days` (ADR 0020). The check-in stays, still
    waiting for review."""
    result = db.execute(delete(Selfie).where(Selfie.created_at < now - timedelta(days=days)))
    deleted = int(result.rowcount)  # type: ignore[attr-defined]
    count_event(db, Event.SELFIE_DELETED_EXPIRED, deleted, now=now)
    db.commit()
    return deleted


def purge_join_requests(db: Session, now: datetime) -> int:
    """An account with no school email that no rep approved within 30 days is deleted, with
    its photo (ADR 0027)."""
    old = select(JoinRequest.user_id).where(
        JoinRequest.created_at < now - timedelta(days=JOIN_REQUEST_DAYS)
    )
    result = db.execute(
        delete(User).where(
            User.id.in_(old),
            User.dept.is_(None),
            ~exists().where(Checkin.user_id == User.id),
        )
    )
    deleted = int(result.rowcount)  # type: ignore[attr-defined]
    count_event(db, Event.JOIN_REQUEST_DELETED, deleted, now=now)
    db.commit()
    return deleted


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
        requests = purge_join_requests(session, SystemClock().now())
        demos = demo.purge(session, SystemClock().now())
        timings = prune_request_stats(session, SystemClock().now(), settings.stats_keep_days)
        session.commit()
    print(
        f"cleared metadata on {n} check-ins; deleted {selfies} selfies, "
        f"{requests} unapproved accounts, {demos} demo classes, {timings} old request timings"
    )
