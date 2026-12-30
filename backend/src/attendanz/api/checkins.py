import ipaddress
from datetime import timedelta
from typing import Any

from fastapi import APIRouter, HTTPException, Request, status
from pydantic import BaseModel, Field, TypeAdapter, ValidationError

from attendanz.checkins.schemas import CheckinBatchOut, CheckinIn, CheckinResult
from attendanz.checkins.service import Reject, RequestMeta, process_checkin
from attendanz.deps import DB, AppClock, AppSecretBox, AppSettings, Student
from attendanz.limits import waited_seconds
from attendanz.metrics import Event, count_event

router = APIRouter(prefix="/checkins", tags=["checkins"])

_item = TypeAdapter(CheckinIn)


class CheckinBatchIn(BaseModel):
    # Items are validated one by one, so one malformed item in an offline batch does not
    # sink the others.
    checkins: list[dict[str, Any]] = Field(min_length=1)


def _valid_ip(host: str | None) -> str | None:
    """Store only a real IP address (a proxy or test client may report something else)."""
    if not host:
        return None
    try:
        return str(ipaddress.ip_address(host))
    except ValueError:
        return None


@router.post("")
def submit_checkins(
    body: CheckinBatchIn,
    request: Request,
    user: Student,
    db: DB,
    clock: AppClock,
    box: AppSecretBox,
    settings: AppSettings,
) -> CheckinBatchOut:
    if len(body.checkins) > settings.checkin_batch_max:
        raise HTTPException(
            status.HTTP_413_CONTENT_TOO_LARGE,
            f"at most {settings.checkin_batch_max} check-ins per request",
        )
    # Judged as of when the request reached the server: waiting in line is not the student's fault.
    now = clock.now() - timedelta(seconds=waited_seconds(request))
    meta = RequestMeta(
        ip_address=_valid_ip(request.client.host if request.client else None),
        user_agent=request.headers.get("user-agent"),
    )
    results: list[CheckinResult] = []
    for index, raw in enumerate(body.checkins):
        try:
            item = _item.validate_python(raw)
        except ValidationError:
            count_event(db, Event.CHECKIN_REJECTED_PREFIX + Reject.MALFORMED, now=now)
            db.commit()
            results.append(CheckinResult(index=index, status="rejected", reason=Reject.MALFORMED))
            continue
        outcome = process_checkin(
            db, settings=settings, box=box, user=user, item=item, now=now, meta=meta
        )
        if outcome.status == "rejected" and outcome.reason:
            count_event(db, Event.CHECKIN_REJECTED_PREFIX + outcome.reason, now=now)
        db.commit()
        results.append(
            CheckinResult(
                index=index,
                status=outcome.status,
                reason=outcome.reason,
                session_id=outcome.session_id,
                checkin_id=outcome.checkin_id,
                score=outcome.score,
                offline=outcome.offline,
            )
        )
    return CheckinBatchOut(results=results)
