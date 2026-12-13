"""The page behind a class's invite link (ADR 0028): how to get in. No sign-in, and nothing
on it but the class's name."""

import html
import re

from fastapi import APIRouter, HTTPException, status
from fastapi.responses import FileResponse, HTMLResponse
from sqlalchemy import select

from attendanz.deps import DB, AppSettings
from attendanz.models import SchoolClass

router = APIRouter(prefix="/join", tags=["invite"])

_SLUG = re.compile(r"^([a-z]{3})-(\d{4})$")

_PAGE = """<!doctype html>
<html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex">
<title>Join {name} on Attendanz</title>
<style>
body{{margin:0;background:#f6f5f0;color:#15151a;font:17px/1.55 system-ui,sans-serif}}
main{{max-width:30rem;margin:0 auto;padding:2.5rem 1.25rem}}
h1{{font-size:1.8rem;line-height:1.2;margin:0 0 1rem}}
li{{margin:.6rem 0}}
a.button{{display:block;text-align:center;background:#15151a;color:#fff;border-radius:14px;
padding:.9rem;text-decoration:none;font-weight:600;margin:1.5rem 0}}
small{{color:#5e5e66}}
</style></head><body><main>
<h1>Join {name} on Attendanz</h1>
<p>Attendanz marks your class attendance from your phone.</p>
{download}
<ol>
<li>Install the app on your Android phone.</li>
<li><b>If you have a school email:</b> sign in with it. You are in {name} automatically.</li>
<li><b>If you do not:</b> tap <b>No school email?</b> and give your name, matric number, an
email and your photo. Your class rep approves you once.</li>
<li>Set up your phone when the app asks. In class, tap <b>Check in</b>.</li>
</ol>
<small>Android only for now.</small>
</main></body></html>"""

_DOWNLOAD = '<a class="button" href="/join/attendanz.apk">Download the app</a>'


@router.get("/attendanz.apk")
def download_app(settings: AppSettings) -> FileResponse:
    path = settings.app_download_file
    if path is None or not path.is_file():
        raise HTTPException(status.HTTP_404_NOT_FOUND, "no download here")
    return FileResponse(
        path, media_type="application/vnd.android.package-archive", filename="attendanz.apk"
    )


@router.get("/{slug}", response_class=HTMLResponse)
def invite_page(slug: str, db: DB, settings: AppSettings) -> HTMLResponse:
    found = _SLUG.match(slug.lower())
    klass = (
        None
        if found is None
        else db.scalar(
            select(SchoolClass).where(
                SchoolClass.dept == found.group(1).upper(),
                SchoolClass.entry_year == int(found.group(2)),
            )
        )
    )
    if klass is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "no such class")
    has_file = settings.app_download_file is not None and settings.app_download_file.is_file()
    return HTMLResponse(
        _PAGE.format(name=html.escape(klass.name), download=_DOWNLOAD if has_file else ""),
        headers={"Content-Security-Policy": "default-src 'none'; style-src 'unsafe-inline'"},
    )
