"""The page behind the button in the sign-in email (ADR 0029): copy the code, or open the app
with it. The code travels after the "#", which browsers do not send, so this server never sees
it here and cannot log it. The page takes no input and reads nothing from the database."""

import secrets

from fastapi import APIRouter
from fastapi.responses import HTMLResponse

from attendanz.deps import AppSettings

router = APIRouter(tags=["sign-in page"])

_PAGE = """<!doctype html>
<html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex">
<title>Your Attendanz code</title>
<style nonce="__NONCE__">
body{margin:0;background:#f0efea;color:#15151a;font:17px/1.55 system-ui,sans-serif}
main{max-width:24rem;margin:0 auto;padding:3rem 1.25rem;text-align:center}
h1{font-size:1.5rem;margin:0 0 1.25rem}
#code{display:block;background:#fbe4d8;border-radius:14px;padding:1rem;
font:700 2.4rem monospace;letter-spacing:.4rem;margin:0 0 1.5rem}
.button{display:block;box-sizing:border-box;width:100%;border:0;border-radius:14px;padding:.95rem;
margin:.7rem 0;font:600 1.05rem system-ui,sans-serif;text-decoration:none;cursor:pointer}
#open{background:#f05a22;color:#15151a}
#copy{background:#15151a;color:#fff}
p{color:#5e5e66;font-size:.95rem}
[hidden]{display:none}
</style></head><body><main>
<div id="found" hidden>
<h1>Your sign-in code</h1>
<output id="code"></output>
<a class="button" id="open" href="#">Sign in on this phone</a>
<button class="button" id="copy" type="button">Copy code</button>
<p>"Sign in" works on the phone where you asked for the code.</p>
</div>
<div id="missing">
<h1>No code here</h1>
<p>Open the email again and type the code into the Attendanz app.</p>
</div>
<script nonce="__NONCE__">
const code = location.hash.slice(1);
if (/^[0-9]{6}$/.test(code)) {
  history.replaceState(null, "", location.pathname);
  document.getElementById("missing").hidden = true;
  document.getElementById("found").hidden = false;
  document.getElementById("code").textContent = code;
  document.getElementById("open").href =
    "intent://signin/" + code + "#Intent;scheme=attendanz;package=__PACKAGE__;end";
  const copy = document.getElementById("copy");
  copy.addEventListener("click", () => navigator.clipboard.writeText(code).then(
    () => { copy.textContent = "Copied"; },
    () => { copy.textContent = "Press and hold the code to copy it"; }));
}
</script>
</main></body></html>"""


@router.get("/code", response_class=HTMLResponse)
def code_page(settings: AppSettings) -> HTMLResponse:
    nonce = secrets.token_urlsafe(16)
    return HTMLResponse(
        _PAGE.replace("__NONCE__", nonce).replace("__PACKAGE__", settings.app_package),
        headers={
            "Content-Security-Policy": f"default-src 'none'; script-src 'nonce-{nonce}'; "
            f"style-src 'nonce-{nonce}'; base-uri 'none'; frame-ancestors 'none'",
            "Cache-Control": "no-store",
            "Referrer-Policy": "no-referrer",
        },
    )
