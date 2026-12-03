# 0002: Sign-in with a one-time code to the school email

Date: 2026-12-03. Status: accepted.

**Decision:** users sign in by entering their school email and the one-time code sent to
it. The server issues a short-lived JWT access token and a rotating refresh token stored
in the database. The **matric number is derived from the student email**, so students never
type it. Staff are recognised by the staff email domain. Check-ins additionally carry a
signature from the bound device key.

**Open:** the exact student and staff email formats (needed in Phase 1), and the email
provider. Until then a mailer interface prints codes to the console in development.

**Limit:** email proves control of the mailbox, not identity. The Phase 4 face check is
the identity proof.
