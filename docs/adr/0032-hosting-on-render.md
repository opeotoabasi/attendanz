# 0032: Hosting the server on Render

Date: 2026-12-16. Status: proposed (owner chose Render on 2026-12-16; not yet deployed).

## Context
The test server ran on the owner's laptop behind a Cloudflare tunnel (systemd services and a
watchdog). That is fine for development but the competition judges will try the app at times
nobody controls, and a laptop can be off, asleep or on bad WiFi. Azure for Students did not
work for the owner. Cost must stay at ₦0.

## Decision
- Render's free tier: a Docker web service and a free PostgreSQL, both in Frankfurt (the
  nearest region on offer). `render.yaml` and `backend/Dockerfile` describe them.
- Free-tier limits accepted for a short competition window: the service sleeps after 15
  minutes without traffic (a free UptimeRobot ping every 5 minutes keeps it awake), the free
  database expires after 30 days and has no backups, the disk is ephemeral.
- The domain stays `api.attendanz.com.ng`, so installed apps need no update. The owner points
  the DNS record at Render (DNS only, not proxied).
- **Email:** Render's free tier blocks SMTP ports, so sign-in codes go through Brevo's HTTPS
  API (`ATTENDANZ_BREVO_API_KEY`) instead of SMTP. SMTP still works elsewhere. The logo in the
  email is fetched from `/payments/logo.png` on our server, not attached.
- **App download:** the disk does not keep files, so `ATTENDANZ_APP_DOWNLOAD_URL` makes
  `/download/attendanz.apk` redirect to the latest release of a small public GitHub repository
  that holds only the app file. The source repository stays private.
- **Database address:** hosts give `postgres://` or `postgresql://`; settings turn it into
  `postgresql+psycopg://`.
- A fresh database, not a copy of the laptop's: it held only test data (the demo class rebuilds
  itself). New JWT and session-encryption secrets.
- Novac's webhook sender check keeps reading `CF-Connecting-IP`, which Render's edge sets
  (reported by users; Render does not document it). The webhook is never believed anyway:
  it only prompts a verify call, so a wrong sender check cannot grant a plan.

## Consequences
- Personal data now sits in Germany instead of Nigeria: a cross-border transfer under the Data
  Protection Act. Listed in docs/data-inventory.md; the privacy notice must say so.
- The retention job (`python -m attendanz.retention`) cannot run on a schedule on the free
  tier. Demo classes are still purged on the next demo request; expired selfies and metadata
  are not deleted until it runs. Run it by hand (Render shell is not free either) or accept
  this for the competition window.
- Nothing verified on Render yet: the Docker build, the sleeping and waking, and the webhook
  header. The image steps were run outside Docker (`uv sync --frozen --no-dev`, start in
  production mode).
