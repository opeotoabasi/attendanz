# 0030: Paying for Attendanz (Novac)

Date: 2026-12-14. Status: accepted (owner).

## Decision
- Every account is free for three months from sign-up. Accounts made before this change get
  three months from the day it went live.
- Then a student pays ₦300 for 6 months (182 days) or ₦500 for a year (365 days), through
  Novac. Attendanz pays Novac's fee, so the student pays exactly the price.
- Class reps, assistants and staff never pay.
- A student whose free months are over and who has not paid cannot check in by themselves:
  the check-in is refused with `not_paid` (judged at the session's start, so a check-in
  queued offline in time still counts). Their rep can still mark them present by hand
  (ADR 0025), so no one loses attendance.
- Paying early adds on: a new period starts when the current one (free or paid) ends.

## How a payment is trusted
- Keys live only on the server (`ATTENDANZ_NOVAC_PUBLIC_KEY`, `ATTENDANZ_NOVAC_SECRET_KEY`).
  The app shows Novac's own page on a screen inside the app (Android's WebView, so no new
  library and nobody leaves the app). There is no script bridge and the page is never read, so
  card details go only to Novac. Only https pages load; wallet, bank and USSD links open
  outside. Novac's Android SDK is not used
  because it puts a key in the app.
- A payment counts only when Novac's verify call says `successful` for our reference, the
  same amount, NGN, and the domain of our keys (test keys never grant from live and the
  reverse). The return address and the webhook body are never believed.
  It must also record how it was paid (`channel`): on 2026-12-14 Novac's test mode reported a
  payment as `successful` (code 00) the moment it was started, with no channel and nobody
  having paid. Without this rule every student could have had a plan for nothing.
- **Test mode cannot prove a payment.** On 2026-12-14 Novac's sandbox reported `successful`,
  with a payment method, after only asking for a transfer account or a USSD code, and for its
  own *failing* test card. So in test mode "I have paid" succeeds without money. A USSD code
  request from the phone also produced a success notice by itself (22:18 that day), so the plan
  was granted with nobody tapping anything.
- **Before going live (do this first):** with live keys, ask for a transfer account, do not
  pay, tap "I have paid", and check the payment stays pending; do the same with a USSD code
  that is never dialled; then pay one for real. Remove
  test-mode payments from the database.
- The app has its own screens for bank transfer (account number and countdown) and USSD (pick
  a bank, dial the code); card, OPay and PalmPay stay on Novac's page, so card details never
  touch our app.
- Webhooks are taken only from Novac's published address (18.233.137.110; Novac signs
  nothing), read from CF-Connecting-IP behind the Cloudflare tunnel, and only make us ask Novac.
- A period is set once per payment, under a row lock, however often we are told.
- **Novac is not asked while the student may still be paying.** In test mode (2026-12-14),
  calling verify on an unpaid payment marked it `successful` with no channel, sent a webhook,
  and made Novac refuse the card afterwards ("Payment failed" on their page). So verify is
  called only after a notice that names a payment method (or about a payment already counted),
  when Novac sends the student back to our return page, or, as a safety net for a lost notice,
  when the student opens the app more than 30 minutes after starting (up to 48 hours).
  `GET /payments/{reference}` only reports what we have recorded.
- In test mode Novac sends a payment's webhook only after verify has been called, never on the
  payment alone. So the app also has an **I have paid** button (`POST
  /payments/{reference}/check`), for when the browser does not bring the student back. A failed or abandoned payment that later
  succeeds is honoured; a reversed one stops counting.
- `scripts/trial.py` ends or shortens someone's free months, for demos.

## Personal data
We keep each payment's reference, plan, amount, status and dates. Novac receives the
student's name and email, and handles the payment itself. See docs/data-inventory.md.

## Planned: automatic yearly renewal (awaiting KYC)
Novac charges a saved naira card again through a "payment link recurring" set up on its
dashboard. It needs finished KYC, their support to switch it on, and works with cards only.
Until then a reminder shows 14 days before the end, and paying early adds on.

## Demo (test keys)
`GET /me/plan` says `test_mode`. The transfer and USSD screens then say no real money moves,
warn against sending any or pressing call, and end with **Simulate payment**, which asks Novac
(its test mode then reports the payment as made). With live keys none of this shows.
