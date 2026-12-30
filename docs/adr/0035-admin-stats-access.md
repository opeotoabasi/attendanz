# 0035: Who may see the statistics

Date: 2026-12-30. Status: accepted (owner approved the plan). Part 2 of 3 of ADR 0034.

## Context
The owner wants a hidden screen in the app: tap the version text in Settings about five times,
give an admin password, see the numbers. Five taps hide the screen but protect nothing: anyone
can read them in the app's code. The server has to do the checking.

## Decision
- **Two locks, both on the server.**
  1. The signed-in account's email is on `ATTENDANZ_ADMIN_EMAILS` (a comma list in the host's
     settings). Anyone else, and everyone while the setting or the hash is missing, gets
     404 "not found": the endpoints look absent.
  2. The admin password, checked against `ATTENDANZ_ADMIN_PASSWORD_HASH`.
- **The password is never stored.** Only a salted scrypt hash (16 MiB memory cost, standard
  library `hashlib.scrypt`, no new library; the cost is kept inside each hash so it can rise
  later). `scripts/admin_password.py` makes it from a password typed twice and prints one line
  for the owner to paste into Render. The password never goes in the repo, a test or a chat.
- **A correct password buys a pass:** a short-lived token (15 minutes) of a different type
  (`typ: admin`) from the sign-in token, tied to the same account. It goes in the
  `X-Admin-Pass` header next to the normal sign-in. Neither token works as the other.
  Missing, expired or someone else's pass answers 403 `admin_pass_required` (not 401, which
  would make the app try to refresh the sign-in).
- **Guessing is limited per account:** five wrong passwords in 30 minutes lock it, even for
  the right one, with 429 and a `Retry-After`. A correct password clears the count. Tries are
  stored as account and time only (table `admin_attempts`), deleted after a day. Tries are
  serialised per account (a row lock), so parallel guesses cannot all slip in before the count.
  Accounts not on the list leave nothing in the database.
- **`POST /admin/unlock`** takes the password and returns the pass. **`GET /admin/stats`**
  returns, for one Nigerian day (today by default) and one bucket size (1 to 240 minutes):
  totals, check-ins per bucket (today stops at the bucket holding "now"), per-route and
  per-bucket answer times, and the daily counters for the 14 days up to that day. With
  `session=<id>` the check-ins are that class's arrival, counted from its start. All numbers;
  no names, emails or photos (a test checks this).

## What this does not protect against
- Someone who has the owner's phone unlocked with the app signed in and knows the password.
- A weak password. The hash slows guessing but cannot fix a password guessable from the
  owner's name or username; the script asks for at least 12 characters and says so.
- A leaked `jwt_secret`, which could forge any token.

## Consequences
- One small table and migration (`e7a3c9d4b186`), no new library.
- The owner sets two settings on Render and nothing works until they do.

## The screen in the app (part 3, 2026-12-30)
- Five quick taps (each within 1.5 seconds of the last) on the version number in About and help
  open **Stats**. `TapSequence` in `:core` counts them. The screen shows a password box, then
  for one Nigerian day: totals, check-ins per 1, 5, 15, 30 or 60 minutes (bars you can touch
  for a bucket's numbers; offline check-ins stacked in grey), how fast the server answers
  (average, slowest, per route), and what was deleted or refused. Charts are drawn by hand on a
  `Canvas`: no chart library.
- The password is sent once and never kept. The pass lives in the view model's memory and is
  dropped when the screen closes. A pass that runs out sends the person back to the password.
- Everyone sees the way in; only an account on the server's list gets past the password box.
  Anyone else is told "This account cannot open the stats."
- Needs `ATTENDANZ_ADMIN_EMAILS` and `ATTENDANZ_ADMIN_PASSWORD_HASH` on the server.
