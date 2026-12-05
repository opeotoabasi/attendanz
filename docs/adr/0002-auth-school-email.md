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

## Update 2026-12-05: the OAU format

Student emails look like `<name part>.eeg2025045@student.oauife.edu.ng`. The department
code is always 3 letters, then the 4-digit entry year, then the serial number. The matric
number is written `EEG/2025/045`. The serial is accepted with 3 to 5 digits, since its
length was not confirmed.

The name part is not checked, because its form varies. Its last word of two or more letters
becomes the suggested display name (`o.edet.` gives "Edet"). The student can change it
(`PATCH /auth/me`).

Staff recognition is left out for now: no staff domain is configured, so only student
emails can sign in. The pattern, matric format and staff domains stay in settings
(`ATTENDANZ_STUDENT_EMAIL_PATTERN`, `ATTENDANZ_MATRIC_FORMAT`, `ATTENDANZ_STAFF_EMAIL_DOMAINS`).
