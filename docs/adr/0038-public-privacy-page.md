# 0038: A public privacy page

Date: 2027-01-02. Status: accepted (owner asked for it while starting on the Play Store).

## Context
Google Play asks for a public web address of a privacy policy. Students also deserve to read
what is kept about them without signing in. The same facts already live in three places: the
consent text in the app, `docs/data-inventory.md`, and the Settings screen's "Privacy and data".

## Decision
- The server serves `GET /privacy`: one plain HTML page, no script, no outside resource, its own
  style under a per-request nonce, `default-src 'none'`. It takes no input and reads nothing
  from the database, so it keeps working even when the database is asleep.
- Its content follows `docs/data-inventory.md` and the consent texts (ADR 0019, 0020): what is
  kept, what is not done, how long, the services that handle it (Brevo in France, Render and
  Neon in Germany, Novac in Nigeria, Google only for opt-in notices) and what the student can do.
- Contact address: `ATTENDANZ_PRIVACY_CONTACT`. Empty, the page says to ask the class rep. The
  address is escaped before it goes into the page.
- Whenever the data inventory changes, this page changes with it (added to CLAUDE.md's rule).

## Consequences and open items
- The page says a student may ask for their account to be deleted. **There is no in-app or
  automatic way to do that yet**: today it would be done by hand in the database. Google Play
  also expects an in-app way to ask for deletion and a web page for it. Needs the owner's
  decision on how, so it is not built.
- The wording about Nigeria's Data Protection Act 2023 is "meant to follow", not a claim of
  compliance. A lawyer should read it before the pilot widens.
- Two rows of the data inventory still say "to confirm" (how long check-in records are kept,
  and where Google handles notices). The page does not make promises about them.
