"""The public privacy page (ADR 0038): what Attendanz keeps, why, for how long, and who else
handles it. It agrees with docs/data-inventory.md and with the text the app shows at sign-up,
and it takes no input and reads nothing from the database."""

import html
import secrets

from fastapi import APIRouter
from fastapi.responses import HTMLResponse

from attendanz.deps import AppSettings

router = APIRouter(tags=["privacy"])

UPDATED = "2 January 2027"

_PAGE = """<!doctype html>
<html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Attendanz privacy</title>
<style nonce="__NONCE__">
body{margin:0;background:#f0efea;color:#15151a;font:17px/1.6 system-ui,sans-serif}
main{max-width:42rem;margin:0 auto;padding:2.5rem 1.25rem 4rem}
h1{font-size:2rem;line-height:1.2;margin:0 0 .5rem}
h2{font-size:1.25rem;margin:2.4rem 0 .6rem}
p,li{color:#2b2b33}
ul{padding-left:1.2rem}
li{margin:.35rem 0}
.lead{font-size:1.1rem}
.small{color:#5e5e66;font-size:.95rem}
.card{background:#fff;border:1px solid #dcdad2;border-radius:14px;padding:1rem 1.2rem;margin:1rem 0}
table{border-collapse:collapse;width:100%;font-size:.95rem}
th,td{text-align:left;vertical-align:top;padding:.55rem .5rem;border-top:1px solid #dcdad2}
th{color:#5e5e66;font-weight:600}
a{color:#b8390c}
</style></head><body><main>
<h1>Privacy at Attendanz</h1>
<p class="small">Last updated __UPDATED__</p>
<p class="lead">Attendanz records who was in a university lecture. To do that well it has to keep
some personal data, including photos of your face. This page says exactly what, why, for how
long, and who else touches it.</p>
__CONTACT__

<h2>What we keep</h2>
<ul>
<li><b>Your school email</b> and the <b>matric number</b> in it, your <b>name</b>, and your class and
department. They identify your account.</li>
<li><b>Your phone's check-in key.</b> The private half never leaves your phone's secure hardware.
We keep the public half, a device ID, and what the hardware reports about the key (its security
level, whether the bootloader is locked, the Android patch level).</li>
<li><b>Each check-in:</b> which class, when, how it was made (Bluetooth, sound or QR), its score
and whether it was accepted. This is the attendance record.</li>
<li><b>The IP address and app version</b> of each check-in, to spot cheating. Deleted after 90 days.</li>
<li><b>Photos of your face:</b> one enrolment photo, and a selfie at some check-ins (tests, some
tutorials, a new phone, a phone with no fingerprint sensor). They are stored encrypted. Your class
rep and assistant reps compare them by eye. No software recognises faces.</li>
<li><b>Marks by hand:</b> if a rep marks you present, we keep who did, why, and any note.</li>
<li><b>Payments:</b> the plan, amount, reference and dates of what you paid, if you pay.</li>
<li><b>Notifications:</b> only if you turn them on, an ID for your phone from Google.</li>
</ul>

<h2>What we do not do</h2>
<ul>
<li>We do not collect your location. On Android 11 and older, Android asks for "location" before
any app may scan Bluetooth. Attendanz uses that permission only for the scan and never reads where you are.</li>
<li>Your fingerprint or face unlock never leaves your phone. Attendanz only learns that it passed.</li>
<li>The microphone listens only while you search for your class (up to a minute), and the camera
is on only while you scan a QR code. Nothing is recorded, saved or sent.</li>
<li>We show no adverts and sell no data.</li>
<li>No software identifies your face. A person looks.</li>
</ul>

<h2>How long we keep it</h2>
<table>
<tr><th>What</th><th>How long</th></tr>
<tr><td>Account, attendance records and marks by hand</td><td>While your account exists</td></tr>
<tr><td>Selfies taken at check-in</td><td>Deleted once a reviewer has decided, or after 7 days</td></tr>
<tr><td>Enrolment photo</td><td>Until you delete it in the app</td></tr>
<tr><td>IP address and app version of check-ins</td><td>90 days</td></tr>
<tr><td>Sign-up requests from students without a school email</td><td>Refused or undecided after 30 days: deleted</td></tr>
<tr><td>Demo class</td><td>7 days</td></tr>
<tr><td>Payments</td><td>While your account exists, and longer if tax law requires it</td></tr>
<tr><td>On your phone: your own recent history</td><td>30 days</td></tr>
</table>

<h2>Who else handles it</h2>
<p>Attendanz uses a few services to run. Some are outside Nigeria, so your data is sent abroad
when they handle it.</p>
<table>
<tr><th>Service</th><th>What it receives</th><th>Where</th></tr>
<tr><td>Brevo</td><td>Your school email and the 6-digit sign-in code, to send it to you</td><td>France</td></tr>
<tr><td>Render</td><td>Every request the app makes, as it passes through the server</td><td>Germany</td></tr>
<tr><td>Neon</td><td>The database: everything above that we keep, with photos encrypted</td><td>Germany</td></tr>
<tr><td>Novac</td><td>Your name, email, the amount and our reference, if you pay. You type card or bank details on Novac's own page, never in Attendanz</td><td>Nigeria</td></tr>
<tr><td>Google</td><td>Only if you turn on class notifications: an ID for your phone, and the course and closing time of each notice</td><td>Outside Nigeria</td></tr>
</table>
<p class="small">Who sees your data inside Attendanz: you, your class rep and assistant reps, and
the person who runs Attendanz. Reps see your check-ins and can mark you present. Photos are shown
in the app only to you and the reps of your class.</p>

<h2>Your choices</h2>
<ul>
<li>See your own attendance any time in the app (History).</li>
<li>Delete your enrolment photo in the app.</li>
<li>Turn class notifications off in Settings.</li>
<li>Ask us to delete your account, or to show or correct your data, using the contact above.
Where the law requires us to keep something, we will tell you what and why.</li>
</ul>
<p>Attendanz is meant to follow Nigeria's Data Protection Act 2023. Your data is used only to
take attendance for your courses.</p>

<h2>Changes</h2>
<p>If what we keep changes, the app asks you to agree again before you go on.</p>
</main></body></html>"""


def _contact(email: str) -> str:
    if not email:
        return '<p class="card">To ask about your data, tell your class rep.</p>'
    safe = html.escape(email, quote=True)
    return f'<p class="card">Questions, or want your data deleted? Write to <a href="mailto:{safe}">{safe}</a>.</p>'


@router.get("/privacy", response_class=HTMLResponse)
def privacy_page(settings: AppSettings) -> HTMLResponse:
    nonce = secrets.token_urlsafe(16)
    body = (
        _PAGE.replace("__NONCE__", nonce)
        .replace("__UPDATED__", UPDATED)
        .replace("__CONTACT__", _contact(settings.privacy_contact))
    )
    return HTMLResponse(
        body,
        headers={
            "Content-Security-Policy": f"default-src 'none'; style-src 'nonce-{nonce}'; "
            "base-uri 'none'; frame-ancestors 'none'",
            "Cache-Control": "public, max-age=3600",
            "Referrer-Policy": "no-referrer",
        },
    )
