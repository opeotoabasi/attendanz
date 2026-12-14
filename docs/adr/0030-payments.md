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
  The app opens Novac's own page; card details never reach us. Novac's Android SDK is not used
  because it puts a key in the app.
- A payment counts only when Novac's verify call says `successful` for our reference, the
  same amount, NGN, and the domain of our keys (test keys never grant from live and the
  reverse). The return address and the webhook body are never believed.
  It must also record how it was paid (`channel`): on 2026-12-14 Novac's test mode reported a
  payment as `successful` (code 00) the moment it was started, with no channel and nobody
  having paid. Without this rule every student could have had a plan for nothing.
- Webhooks are taken only from Novac's published address (18.233.137.110; Novac signs
  nothing), read from CF-Connecting-IP behind the Cloudflare tunnel, and only make us ask Novac.
- A period is set once per payment, under a row lock, however often we are told.
- Unfinished payments of the last 48 hours are asked about again whenever the student opens
  the app, so a missed webhook costs nothing. A failed or abandoned payment that later
  succeeds is honoured; a reversed one stops counting.
- `scripts/trial.py` ends or shortens someone's free months, for demos.

## Personal data
We keep each payment's reference, plan, amount, status and dates. Novac receives the
student's name and email, and handles the payment itself. See docs/data-inventory.md.
