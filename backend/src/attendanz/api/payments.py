"""Paying for Attendanz through Novac (ADR 0030).

The phone never says whether a payment worked: it opens Novac's page, then asks us what we
know. We learn it from Novac, asked after its notice (the webhook) or when the student comes
back from its page, and never while they may still be paying (see billing).
"""

import html
import logging
from datetime import datetime
from pathlib import Path
from typing import Annotated, Any, Literal

from fastapi import APIRouter, Depends, HTTPException, Request, status
from fastapi.responses import FileResponse, HTMLResponse
from pydantic import BaseModel, Field
from sqlalchemy import select

from attendanz import billing
from attendanz.deps import DB, AppClock, AppSettings, CurrentUser
from attendanz.models import Payment
from attendanz.novac import Novac, NovacError

log = logging.getLogger(__name__)

router = APIRouter(tags=["payments"])


def get_novac(request: Request) -> Novac | None:
    novac: Novac | None = request.app.state.novac
    return novac


AppNovac = Annotated[Novac | None, Depends(get_novac)]


class PlanOut(BaseModel):
    id: str
    label: str
    amount: int


class PaymentOut(BaseModel):
    reference: str
    plan: str
    amount: int
    status: str
    created_at: datetime
    period_end: datetime | None


class MyPlanOut(BaseModel):
    state: Literal["free", "trial", "paid", "expired"]
    access_until: datetime | None
    days_left: int | None
    can_pay: bool
    plans: list[PlanOut]
    payments: list[PaymentOut]
    # The latest payment, if it was started and we have not seen it paid: the app offers
    # "I have paid" for it.
    unfinished: str | None = None
    # Test keys: no real money moves, and the app says so.
    test_mode: bool = False


def _payment_out(p: Payment) -> PaymentOut:
    return PaymentOut(
        reference=p.reference,
        plan=p.plan,
        amount=p.amount,
        status=p.status,
        created_at=p.created_at,
        period_end=p.period_end if p.status == billing.PAID else None,
    )


@router.get("/me/plan")
def my_plan(user: CurrentUser, db: DB, clock: AppClock, novac: AppNovac) -> MyPlanOut:
    """Free, in the free months, paid until when, or over; and how to pay."""
    now = clock.now()
    if novac is not None:
        billing.settle_open(db, novac, user.id, now)
        db.commit()
    state = billing.plan_state(db, user, now)
    payments = db.scalars(
        select(Payment)
        .where(Payment.user_id == user.id, Payment.status.in_((billing.PAID, "reversed")))
        .order_by(Payment.created_at.desc())
    ).all()
    return MyPlanOut(
        state=state.state,
        access_until=state.access_until,
        days_left=state.days_left,
        can_pay=novac is not None and state.state != "free",
        plans=[PlanOut(id=p.id, label=p.label, amount=p.amount) for p in billing.PLANS.values()],
        payments=[_payment_out(p) for p in payments],
        unfinished=billing.unfinished(db, user.id, now) if novac is not None else None,
        test_mode=novac is not None and novac.domain == "test",
    )


class StartIn(BaseModel):
    plan: str
    # "page" is Novac's own page (card, OPay, PalmPay); the others are screens of the app.
    method: Literal["page", "transfer", "ussd"] = "page"
    bank_code: str | None = Field(None, max_length=10)


class TransferOut(BaseModel):
    bank_name: str
    account_number: str
    account_name: str
    amount: float
    expires_in_minutes: int


class StartOut(BaseModel):
    reference: str
    checkout_url: str | None = None
    transfer: TransferOut | None = None
    dial: str | None = None


def _no_payments() -> HTTPException:
    return HTTPException(status.HTTP_503_SERVICE_UNAVAILABLE, "Payments are not set up yet.")


def _unreachable() -> HTTPException:
    return HTTPException(
        status.HTTP_502_BAD_GATEWAY, "The payment service could not be reached. Try again."
    )


@router.post("/payments", status_code=status.HTTP_201_CREATED)
def start_payment(
    body: StartIn,
    user: CurrentUser,
    db: DB,
    clock: AppClock,
    settings: AppSettings,
    novac: AppNovac,
) -> StartOut:
    if novac is None:
        raise _no_payments()
    site = settings.public_url.rstrip("/")
    try:
        started = billing.start_payment(
            db,
            novac,
            user,
            body.plan,
            clock.now(),
            f"{site}/payments/return" if site else None,
            method=body.method,
            bank_code=body.bank_code,
            logo_url=f"{site}/payments/logo.png" if site else None,
        )
    except billing.PaymentRefused as exc:
        raise HTTPException(status.HTTP_409_CONFLICT, str(exc)) from None
    except NovacError:
        db.commit()  # keep the failed attempt on record
        raise _unreachable() from None
    db.commit()
    t = started.transfer
    return StartOut(
        reference=started.payment.reference,
        checkout_url=started.checkout_url,
        transfer=None
        if t is None
        else TransferOut(
            bank_name=t.bank_name,
            account_number=t.account_number,
            account_name=t.account_name,
            amount=t.amount,
            expires_in_minutes=t.expires_in_minutes,
        ),
        dial=started.dial,
    )


class BankOut(BaseModel):
    code: str
    name: str


# The fixed addresses come before /payments/{reference}, which would otherwise take them.
@router.get("/payments/ussd-banks")
def ussd_banks(user: CurrentUser, novac: AppNovac) -> list[BankOut]:
    if novac is None:
        raise _no_payments()
    try:
        return [BankOut(code=b.code, name=b.name) for b in novac.ussd_banks()]
    except NovacError:
        raise _unreachable() from None


@router.get("/payments/logo.png", include_in_schema=False)
def logo() -> FileResponse:
    """Our logo, for the top of Novac's payment page."""
    return FileResponse(Path(__file__).parents[1] / "email_logo.png", media_type="image/png")


def _sender(request: Request) -> str | None:
    # Behind the Cloudflare tunnel the visitor's address is in CF-Connecting-IP, which
    # Cloudflare sets itself; the server only listens on this machine.
    return request.headers.get("cf-connecting-ip") or (
        request.client.host if request.client else None
    )


@router.post("/payments/webhook")
async def novac_webhook(
    request: Request, db: DB, clock: AppClock, settings: AppSettings, novac: AppNovac
) -> dict[str, bool]:
    """A notice from Novac. Only taken from Novac's address, and even then only as a reason
    to ask Novac: the body is never believed."""
    if _sender(request) not in settings.novac_webhook_ips:
        log.warning("payment notice from an unknown address refused")
        raise HTTPException(status.HTTP_403_FORBIDDEN, "forbidden")
    try:
        body: Any = await request.json()
    except ValueError:
        return {"received": True}
    data = body.get("data") if isinstance(body, dict) else None
    reference = None
    if isinstance(data, dict):
        reference = data.get("transactionReference") or data.get("reference")
        # For tracing only, never believed. No names, emails or card details.
        log.info(
            "payment notice reference=%.64s status=%.24s channel=%.24s",
            reference,
            data.get("status"),
            data.get("channel"),
        )
    if (
        novac is not None
        and isinstance(data, dict)
        and isinstance(reference, str)
        and len(reference) <= 64
    ):
        billing.on_notice(db, novac, reference, bool(data.get("channel")), clock.now())
        db.commit()
    return {"received": True}


_RETURN_PAGE = """<!doctype html>
<html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex">
<title>Attendanz payment</title>
<style>
body{{margin:0;background:#f0efea;color:#15151a;font:17px/1.55 system-ui,sans-serif}}
main{{max-width:24rem;margin:0 auto;padding:3rem 1.25rem;text-align:center}}
h1{{font-size:1.6rem;margin:0 0 .75rem}}
p{{color:#5e5e66}}
a{{display:block;background:#f05a22;color:#15151a;border-radius:14px;padding:.95rem;
margin:1.5rem 0;font-weight:600;text-decoration:none}}
</style></head><body><main>
<h1>{title}</h1>
<p>{text}</p>
<a href="intent://paid#Intent;scheme=attendanz;package={package};end">Back to Attendanz</a>
</main></body></html>"""


@router.get("/payments/return", response_class=HTMLResponse, include_in_schema=False)
def payment_return(
    db: DB, clock: AppClock, settings: AppSettings, novac: AppNovac, reference: str = ""
) -> HTMLResponse:
    """Where Novac sends the student after paying. What the address says is not believed:
    we ask Novac."""
    payment = None
    if novac is not None and reference and len(reference) <= 64:
        payment = billing.settle(db, novac, reference, clock.now())
        db.commit()
    if payment is not None and payment.status == billing.PAID and payment.period_end is not None:
        title = "Payment received"
        text = f"Thank you. Attendanz is yours until {payment.period_end:%d %b %Y}."
    elif payment is not None and payment.status in ("pending", "verification_pending"):
        title, text = (
            "Almost there",
            "Your payment is still being confirmed. The app shows it once it is.",
        )
    else:
        title, text = "Not paid", "The payment did not go through. Nothing was taken for Attendanz."
    page = _RETURN_PAGE.format(
        title=html.escape(title), text=html.escape(text), package=html.escape(settings.app_package)
    )
    return HTMLResponse(
        page,
        headers={
            "Content-Security-Policy": "default-src 'none'; style-src 'unsafe-inline'",
            "Cache-Control": "no-store",
            "Referrer-Policy": "no-referrer",
        },
    )


# After /payments/return, which would otherwise be taken for a reference.
@router.get("/payments/{reference}")
def payment_status(reference: str, user: CurrentUser, db: DB) -> PaymentOut:
    """The app asks this when the student comes back to it: what we know so far. Novac is
    not asked here, because the student may only be switching to their bank app."""
    payment = db.scalar(select(Payment).where(Payment.reference == reference))
    if payment is None or payment.user_id != user.id:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "no such payment")
    return _payment_out(payment)


@router.post("/payments/{reference}/check")
def i_have_paid(
    reference: str, user: CurrentUser, db: DB, clock: AppClock, novac: AppNovac
) -> PaymentOut:
    """The student says they have finished paying, so it is now safe to ask Novac."""
    payment = db.scalar(select(Payment).where(Payment.reference == reference))
    if payment is None or payment.user_id != user.id:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "no such payment")
    if novac is not None and payment.status in billing.OPEN_STATUSES:
        payment = billing.settle(db, novac, reference, clock.now()) or payment
        db.commit()
    return _payment_out(payment)
