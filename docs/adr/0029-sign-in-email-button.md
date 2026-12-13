# 0029: A button in the sign-in email

Date: 2026-12-13. Status: accepted (owner).

## Context
The owner wants to copy the code, or sign in with a tap, from the email. Email apps run no code,
so nothing can copy from inside an email. Brevo rewrites links to count clicks and we have found
no way to turn that off, so a link cannot be relied on to open the app directly.

## Decision
- The email has one button, "Use this code", to `GET /code#<code>` on our server. The code is
  after the "#", which browsers do not send, so it never reaches our server or its logs.
- The page has "Sign in on this phone" (an `intent://` link naming the app's package, so no other
  app can take it) and "Copy code".
- The app takes a code from a link only if it asked for one itself (in memory, or the address
  remembered for 15 minutes), so a link sent by someone else cannot sign the phone in to their
  account. A first-time user still has to agree to the data text.
- Signing up with no school email is not finished by link if the app was closed meanwhile.

## Consequences
- Brevo can see when the button was tapped (in docs/data-inventory.md and the privacy page).
- Email is now a way into the app only for the person who can read it, as before.
- `ATTENDANZ_PUBLIC_URL` turns the button on; `ATTENDANZ_APP_PACKAGE` names the app to open.
