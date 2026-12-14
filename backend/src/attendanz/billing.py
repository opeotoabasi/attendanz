"""Who may check in by themselves, and paying for it (ADR 0030).

Every account is free for three months. After that a student pays ₦300 for six months or
₦500 for a year. Class reps and assistants never pay. A student who has not paid cannot
check in, but their rep can still mark them present by hand, so nobody loses attendance.

A payment counts only once Novac itself says so (never what the phone or a webhook claims),
for the right reference, amount and currency, and only once however often we are told.

Novac is only asked when there is a sign that the student has finished paying (they come back
from its page or say so, a notice names how it was paid, or half an hour has passed), never
while they may still be paying: in its test mode, asking about an unpaid payment marks it
"successful" with no payment, and Novac then refuses the student's card (seen 2026-12-14).
"""

import logging
import secrets
import uuid
from dataclasses import dataclass
from datetime import datetime, timedelta

from sqlalchemy import func, select
from sqlalchemy.orm import Session

from attendanz.models import ClassRoleRow, Payment, User, UserRole
from attendanz.novac import Checkout, Novac, NovacError, TransferAccount, Verified

log = logging.getLogger(__name__)


@dataclass(frozen=True)
class Plan:
    id: str
    label: str
    amount: int  # naira
    days: int


PLANS = {
    "half": Plan("half", "6 months", 300, 182),
    "year": Plan("year", "1 year", 500, 365),
}

PAID = "successful"
# Still waiting for an answer, or an answer that may yet change (a failed or abandoned
# payment can still become successful): checked again for this long.
OPEN_STATUSES = ("pending", "verification_pending", "failed", "abandoned")
RECHECK_FOR = timedelta(hours=48)
# Without a notice from Novac, ask only once the student has surely left the payment page.
ASK_AFTER = timedelta(minutes=30)
STARTS_PER_HOUR = 10


def is_free(db: Session, user: User) -> bool:
    """Staff, and the reps and assistants of any class, never pay."""
    if user.role is not UserRole.STUDENT:
        return True
    return (
        db.scalar(select(ClassRoleRow.user_id).where(ClassRoleRow.user_id == user.id).limit(1))
        is not None
    )


def paid_until(db: Session, user_id: uuid.UUID) -> datetime | None:
    found: datetime | None = db.scalar(
        select(func.max(Payment.period_end)).where(
            Payment.user_id == user_id, Payment.status == PAID
        )
    )
    return found


def access_until(db: Session, user: User) -> datetime:
    paid = paid_until(db, user.id)
    return max(user.trial_ends_at, paid) if paid is not None else user.trial_ends_at


def may_check_in(db: Session, user: User, at: datetime) -> bool:
    return is_free(db, user) or at < access_until(db, user)


@dataclass(frozen=True)
class PlanState:
    state: str  # free | trial | paid | expired
    access_until: datetime | None
    days_left: int | None


def plan_state(db: Session, user: User, now: datetime) -> PlanState:
    if is_free(db, user):
        return PlanState("free", None, None)
    until = access_until(db, user)
    paid = paid_until(db, user.id)
    if until <= now:
        return PlanState("expired", until, 0)
    days = (until - now).days
    return PlanState(
        "paid" if paid is not None and paid > user.trial_ends_at else "trial", until, days
    )


class PaymentRefused(Exception):
    """Why a payment cannot be started, in words for the student."""


@dataclass(frozen=True)
class Started:
    """A payment just begun, with what the student needs to make it."""

    payment: Payment
    checkout_url: str | None = None  # "page": Novac's own page
    transfer: TransferAccount | None = None  # "transfer": where to send the money
    dial: str | None = None  # "ussd": what to dial


def start_payment(
    db: Session,
    novac: Novac,
    user: User,
    plan_id: str,
    now: datetime,
    return_url: str | None,
    *,
    method: str = "page",
    bank_code: str | None = None,
    logo_url: str | None = None,
) -> Started:
    """Record the attempt, then ask Novac for what the student needs to pay by `method`.
    Each attempt is a new payment. Caller commits."""
    if method == "ussd" and not bank_code:
        raise PaymentRefused("Choose your bank.")
    plan = PLANS.get(plan_id)
    if plan is None:
        raise PaymentRefused("Unknown plan.")
    if is_free(db, user):
        raise PaymentRefused("Class reps and assistants use Attendanz for free.")
    recent = db.scalar(
        select(func.count()).where(
            Payment.user_id == user.id, Payment.created_at > now - timedelta(hours=1)
        )
    )
    if (recent or 0) >= STARTS_PER_HOUR:
        raise PaymentRefused("Too many payment attempts. Try again in an hour.")
    payment = Payment(
        user_id=user.id,
        reference="ATZ" + secrets.token_hex(16).upper(),
        plan=plan.id,
        amount=plan.amount,
        status="pending",
        created_at=now,
    )
    db.add(payment)
    db.flush()
    first, _, last = (user.name or "Student").strip().partition(" ")
    try:
        url = novac.start(
            Checkout(
                reference=payment.reference,
                amount=plan.amount,
                email=user.email,
                first_name=first or "Student",
                last_name=last or (user.matric_no or "Attendanz"),
                description=f"Attendanz, {plan.label}",
                redirect_url=return_url,
                logo_url=logo_url,
            )
        )
        if method == "transfer":
            return Started(payment, transfer=novac.bank_transfer(payment.reference))
        if method == "ussd":
            assert bank_code is not None  # noqa: S101 - checked above
            return Started(payment, dial=novac.ussd(payment.reference, bank_code))
    except NovacError:
        payment.status = "failed"
        raise
    return Started(payment, checkout_url=url)


def _matches(payment: Payment, v: Verified, domain: str) -> bool:
    return (
        v.reference == payment.reference
        and v.currency == "NGN"
        and abs(v.amount - payment.amount) < 0.005
        and v.domain == domain
    )


def settle(db: Session, novac: Novac, reference: str, now: datetime) -> Payment | None:
    """Ask Novac how a payment ended and act on it, once. Caller commits. Safe to call any
    number of times, from the return page, a webhook or the app."""
    payment = db.scalar(select(Payment).where(Payment.reference == reference).with_for_update())
    if payment is None:
        return None
    try:
        verified = novac.verify(reference)
    except NovacError:
        return payment  # try again later; nothing is decided on a failed call
    if not _matches(payment, verified, novac.domain):
        log.warning("payment details do not match reference=%s", reference)
        payment.status = "mismatch"
        payment.verified_at = now
        return payment
    status = verified.status
    # Novac's test mode reports a payment as successful as soon as it is started, before anyone
    # has paid (seen 2026-12-14). Such a one records no way of paying, so it is still pending.
    if status == PAID and not verified.channel:
        status = "pending"
    if status == PAID and payment.period_end is None:
        # Lock the student, so two payments confirmed at once queue one after the other.
        user = db.get(User, payment.user_id, with_for_update=True)
        assert user is not None  # noqa: S101 - the foreign key guarantees it
        start = max(now, access_until(db, user))
        payment.period_start = start
        payment.period_end = start + timedelta(days=PLANS[payment.plan].days)
        log.info("payment granted reference=%s user_id=%s", reference, user.id)
    payment.status = status
    payment.verified_at = now
    return payment


def unfinished(db: Session, user_id: uuid.UUID, now: datetime) -> str | None:
    """The reference of the latest payment, if it is recent and not yet seen paid."""
    last = db.scalar(
        select(Payment)
        .where(Payment.user_id == user_id)
        .order_by(Payment.created_at.desc())
        .limit(1)
    )
    if last is None or last.status not in OPEN_STATUSES or last.created_at <= now - RECHECK_FOR:
        return None
    return last.reference


def on_notice(
    db: Session, novac: Novac, reference: str, names_payment_method: bool, now: datetime
) -> None:
    """Novac says something happened. Ask it, unless the notice shows that nobody has paid
    yet; a payment already counted is always asked about again (it may have been reversed)."""
    status = db.scalar(select(Payment.status).where(Payment.reference == reference))
    if status is not None and (names_payment_method or status == PAID):
        settle(db, novac, reference, now)


def settle_open(db: Session, novac: Novac, user_id: uuid.UUID, now: datetime) -> None:
    """Catch up with this student's unfinished payments, in case a notice never came."""
    refs = db.scalars(
        select(Payment.reference).where(
            Payment.user_id == user_id,
            Payment.status.in_(OPEN_STATUSES),
            Payment.created_at > now - RECHECK_FOR,
            Payment.created_at <= now - ASK_AFTER,
        )
    ).all()
    for ref in refs:
        settle(db, novac, ref, now)
