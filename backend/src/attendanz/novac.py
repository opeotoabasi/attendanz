"""Novac, the payment provider (ADR 0030), behind an interface so tests need no network.

Only two calls are used: start a checkout (the student pays on Novac's own page, so card
details never reach us) and ask how a payment ended. Keys are never logged.
"""

import json
import logging
import urllib.error
import urllib.request
from dataclasses import dataclass
from typing import Any, Protocol

log = logging.getLogger(__name__)


class NovacError(Exception):
    """Novac could not be reached, or answered with something unusable."""


@dataclass(frozen=True)
class Checkout:
    reference: str
    amount: int  # naira
    email: str
    first_name: str
    last_name: str
    description: str
    redirect_url: str | None


@dataclass(frozen=True)
class Verified:
    """What Novac says about a payment. Only this decides whether a student has paid."""

    reference: str
    status: str
    amount: float
    currency: str
    domain: str  # "test" or "live"
    # How it was paid ("card", ...). Empty on a payment nobody has made.
    channel: str = ""


class Novac(Protocol):
    @property
    def domain(self) -> str:
        """ "test" or "live": the only kind of payment these keys can take."""
        ...

    def start(self, checkout: Checkout) -> str:
        """Create the payment; returns the page where the student pays."""
        ...

    def verify(self, reference: str) -> Verified: ...


class HttpNovac:
    def __init__(
        self, base_url: str, public_key: str, secret_key: str, timeout: float = 15
    ) -> None:
        self.base_url = base_url.rstrip("/")
        self._public, self._secret = public_key, secret_key
        self.timeout = timeout

    @property
    def domain(self) -> str:
        """The kind of payment these keys make: test keys cannot take real money."""
        return "live" if self._secret.startswith("nc_live") else "test"

    def _call(self, method: str, path: str, key: str, body: dict[str, Any] | None = None) -> Any:
        data = None if body is None else json.dumps(body).encode()
        req = urllib.request.Request(  # noqa: S310 (a fixed https base address)
            self.base_url + path,
            data=data,
            method=method,
            headers={
                "Authorization": f"Bearer {key}",
                "Content-Type": "application/json",
                "Accept": "application/json",
            },
        )
        try:
            with urllib.request.urlopen(req, timeout=self.timeout) as resp:  # noqa: S310
                payload = json.load(resp)
        except urllib.error.HTTPError as exc:
            log.warning("novac %s %s answered %s", method, path.split("/")[3], exc.code)
            raise NovacError(f"novac answered {exc.code}") from exc
        except (urllib.error.URLError, OSError, ValueError) as exc:
            log.warning("novac %s unreachable: %s", method, type(exc).__name__)
            raise NovacError("novac unreachable") from exc
        if not isinstance(payload, dict) or payload.get("status") is not True:
            raise NovacError("novac refused the request")
        return payload.get("data")

    def start(self, checkout: Checkout) -> str:
        body: dict[str, Any] = {
            "transactionReference": checkout.reference,
            "amount": checkout.amount,
            "currency": "NGN",
            "checkoutCustomerData": {
                "email": checkout.email,
                "firstName": checkout.first_name,
                "lastName": checkout.last_name,
            },
            "checkoutCustomizationData": {
                "paymentDescription": checkout.description,
                "checkoutModalTitle": "Attendanz",
            },
        }
        if checkout.redirect_url:
            body["redirectUrl"] = checkout.redirect_url
        data = self._call("POST", "/api/v1/initiate", self._public, body)
        url = data.get("paymentRedirectUrl") if isinstance(data, dict) else None
        if not isinstance(url, str) or not url.startswith("https://"):
            raise NovacError("no payment page in the answer")
        return url

    def verify(self, reference: str) -> Verified:
        data = self._call("GET", f"/api/v1/checkout/{reference}/verify", self._secret)
        if not isinstance(data, dict):
            raise NovacError("no payment in the answer")
        try:
            return Verified(
                reference=str(data["transactionReference"]),
                status=str(data["status"]).lower(),
                amount=float(data["amount"]),
                currency=str(data["currency"]).upper(),
                domain=str(data.get("domain") or "").lower(),
                channel=str(data.get("channel") or "").lower(),
            )
        except (KeyError, TypeError, ValueError) as exc:
            raise NovacError("unexpected payment details") from exc
