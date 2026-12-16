"""Where the app is downloaded without an app store: a page with a button, the steps and a QR
code. Public, and it takes no input. The file is whatever `app_download_file` points at, which
the build replaces each time (android/app/build.gradle.kts)."""

from datetime import datetime
from pathlib import Path
from zoneinfo import ZoneInfo

from fastapi import APIRouter, HTTPException, status
from fastapi.responses import FileResponse, HTMLResponse, RedirectResponse
from reportlab.graphics.barcode.qrencoder import QRCode, QRErrorCorrectLevel

from attendanz.deps import AppSettings

router = APIRouter(prefix="/download", tags=["download"])

_PAGE = """<!doctype html>
<html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Get Attendanz</title>
<style>
body{{margin:0;background:#f0efea;color:#15151a;font:17px/1.55 system-ui,sans-serif}}
main{{max-width:26rem;margin:0 auto;padding:2.5rem 1.25rem}}
h1{{font-size:2rem;line-height:1.2;margin:0 0 .25rem}}
.lead{{color:#5e5e66;margin:0 0 1.5rem}}
a.button{{display:block;text-align:center;background:#f05a22;color:#15151a;border-radius:14px;
padding:1rem;text-decoration:none;font-weight:700;font-size:1.1rem}}
small{{display:block;text-align:center;color:#5e5e66;margin:.6rem 0 1.5rem}}
ol{{background:#fff;border-radius:16px;padding:1rem 1rem 1rem 2.4rem;margin:0}}
li{{margin:.5rem 0}}
figure{{margin:1.5rem 0 0;text-align:center;color:#5e5e66}}
svg{{width:11rem;height:11rem;background:#fff;border-radius:14px;padding:.75rem}}
</style></head><body><main>
<h1>Attendanz</h1>
<p class="lead">Right place. Right person. Attendance from the phone you already have.</p>
{action}
<ol>
<li>Tap <b>Download for Android</b>, then open the file.</li>
<li>If your phone asks, allow installing from this source. It is not from the Play Store, so
you may see a warning.</li>
<li>Sign in with your school email. No school email? Tap <b>No school email?</b> and your class
rep approves you.</li>
</ol>
{qr}
</main></body></html>"""


def _file(path: Path | None) -> Path | None:
    return path if path is not None and path.is_file() else None


def _qr_svg(text: str) -> str:
    """The QR code of `text` as inline SVG, drawn from ReportLab's encoder."""
    code = QRCode(None, QRErrorCorrectLevel.M)
    code.addData(text)
    code.make()
    size = code.getModuleCount()
    squares = "".join(
        f"M{col} {row}h1v1h-1z"
        for row in range(size)
        for col in range(size)
        if code.isDark(row, col)
    )
    return (
        f'<svg viewBox="0 0 {size} {size}" role="img" aria-label="QR code for this page">'
        f'<path fill="#15151a" d="{squares}"/></svg>'
    )


@router.get("", response_class=HTMLResponse)
def page(settings: AppSettings) -> HTMLResponse:
    apk = _file(settings.app_download_file)
    if settings.app_download_url:
        action = (
            '<a class="button" href="/download/attendanz.apk">Download for Android</a>'
            "<small>Android 8 or newer</small>"
        )
    elif apk is None:
        action = "<small>The app is not available right now.</small>"
    else:
        built = datetime.fromtimestamp(apk.stat().st_mtime, ZoneInfo("Africa/Lagos"))
        megabytes = apk.stat().st_size / 1_000_000
        action = (
            '<a class="button" href="/download/attendanz.apk">Download for Android</a>'
            f"<small>{megabytes:.0f} MB · Android 8 or newer · updated "
            f"{built:%d %b, %H:%M}</small>"
        )
    site = settings.public_url.rstrip("/")
    qr = (
        f"<figure>{_qr_svg(site + '/download')}<figcaption>Scan to open on a phone</figcaption>"
        "</figure>"
        if site
        else ""
    )
    return HTMLResponse(
        _PAGE.format(action=action, qr=qr),
        headers={
            "Content-Security-Policy": "default-src 'none'; style-src 'unsafe-inline'",
            "Cache-Control": "no-store",
        },
    )


@router.get("/attendanz.apk", response_model=None)
def apk_file(settings: AppSettings) -> FileResponse | RedirectResponse:
    if settings.app_download_url:
        # The file lives on a release page, since this host keeps no files between restarts.
        return RedirectResponse(settings.app_download_url, status.HTTP_302_FOUND)
    apk = _file(settings.app_download_file)
    if apk is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "no download here")
    # Never cached on the way: a new build must reach the next person.
    return FileResponse(
        apk,
        media_type="application/vnd.android.package-archive",
        filename="attendanz.apk",
        headers={"Cache-Control": "no-store"},
    )
