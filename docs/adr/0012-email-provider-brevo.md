# 0012: Sign-in codes are sent through Brevo over SMTP

Date: 2026-12-05. Status: accepted (the project owner chose Brevo).

**Decision:** in production, the server sends sign-in codes through Brevo's SMTP relay
(`smtp-relay.brevo.com`, port 587). It uses STARTTLS with certificate checks and logs in
with an SMTP key. It uses Python's own `smtplib`, so no new library is needed. Development
still prints codes to the console. Moving to another provider (Mailjet, Resend, ZeptoMail)
means changing only settings.

**Why Brevo:** its free plan allows 300 emails a day (checked 2026-12-05). Codes are only
sent when someone signs in, which is about once per student per phone, so the free plan
covers a pilot. Mailjet's free plan (200 a day) is the backup if the cap is ever hit, for
example a large class's first day.

**What Brevo receives:** the student's school email address and the 6-digit code, which
is useless after 10 minutes or one use. Brevo is a French company, so this is a transfer
of personal data outside Nigeria, under the NDPA (2023). It must be stated in the privacy
notice (see data-inventory.md).

**Needed before production:** a sending domain owned by the project, with SPF and DKIM
records set up in Brevo. Codes sent "from" a Gmail address through a relay tend to be
marked as spam by the receiving mail servers. The project needs that domain before the
pilot.

**Failure:** if Brevo cannot be reached, `POST /auth/request-code` answers 503 "try
again", and the code is not shown anywhere. Failures are logged without the code or the
key.
