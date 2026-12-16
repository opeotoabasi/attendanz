# Moving the server to Render (ADR 0032)

Total: about 45 minutes, most of it waiting. Cost: ₦0 (Render may ask for a card at sign-up;
we could not confirm. If it does, stop and tell the project owner).

Your settings file: `~/.local/share/attendanz-dev/render.env` (never commit it; delete it
once Render has the values).

## 1. A public place for the app file (5 min)
Render keeps no files, so the app file goes on a small public GitHub repository that holds
only the app. The source repository stays private.

    gh repo create opeotoabasi/attendanz-app --public --add-readme \
      --description "Attendanz Android app downloads"
    gh release create latest dist/attendanz.apk --repo opeotoabasi/attendanz-app \
      --title "Latest build" --notes "The newest Attendanz Android build."

(No `gh`? Make the repository on github.com with a README, then Releases > Create a new
release, tag `latest`, drag `dist/attendanz.apk` in, Publish.)

Check: https://github.com/opeotoabasi/attendanz-app/releases/latest/download/attendanz.apk
downloads the file. **After every new build**, replace the file:

    gh release upload latest dist/attendanz.apk --clobber --repo opeotoabasi/attendanz-app

## 2. A Brevo API key (5 min)
Brevo dashboard > your name (top right) > **SMTP & API** > **API Keys** tab > **Generate a new
API key** > name it `render` > copy it (shown once; starts `xkeysib-`). This is not the SMTP key.
Open `render.env` and replace `PASTE_YOUR_BREVO_API_KEY_HERE` with it.
If emails later fail with "unrecognised IP", Brevo's **Security > Authorised IPs** is on:
turn it off, because Render's address changes.

## 3. Render (15 min plus build time)
1. https://render.com > sign up **with GitHub**.
2. **New +** > **Blueprint** > connect the `attendanz` repository (allow Render to read it) >
   branch `main` > Render reads `render.yaml` and lists a web service `attendanz-api` and a
   database `attendanz-db`, both Free, Frankfurt > **Apply**.
3. The first build starts and will fail at start-up: its settings are missing. That is expected.
4. Open `attendanz-api` > **Environment** > **Add from .env** > paste the whole of `render.env`
   > **Save**. Render builds again (5 to 10 minutes).
5. When it says **Live**, open `https://<your-service>.onrender.com/health` (the address is at
   the top of the service page). It should answer `{"status":"ok"}`.

## 4. Point your domain at Render (10 min)
1. Render > `attendanz-api` > **Settings** > **Custom Domains** > **Add** > `api.attendanz.com.ng`.
   Render shows a target such as `attendanz-api-xxxx.onrender.com`.
2. Cloudflare > attendanz.com.ng > **DNS** > the `api` record (a CNAME to
   `<something>.cfargotunnel.com`). **Write that old target down**: it is your way back.
3. Edit it: target = the Render address, **Proxy status = DNS only** (grey cloud). Save.
4. Render > **Verify**. A certificate arrives within a few minutes.
5. Check https://api.attendanz.com.ng/health from your phone on mobile data.
   (The laptop tunnel can stay running; it is simply no longer used.)

Way back: put the old target in the `api` record again, with the orange cloud.

## 5. Keep it awake (5 min)
https://uptimerobot.com > sign up free > **Add New Monitor** > HTTP(s) > URL
`https://api.attendanz.com.ng/health` > interval **5 minutes** > Create.
Without it the service sleeps after 15 minutes and the first request waits about a minute.

## 6. Check the whole thing
1. Sign in on a phone: the code email arrives (check spam), the logo shows, "Use this code" works.
2. Open https://api.attendanz.com.ng/download: it downloads the app via the GitHub file.
3. **Try the demo class**. Pay with Simulate payment on a student account.
4. The database is empty: everyone signs up again. The first person of a class with no rep can
   declare themselves rep (ADR 0028), so you do not need the admin script.
5. Okutade and everyone else need the newest app from the download page.

## Remember
- The free database **expires 30 days after creation** and has no backups. Put the date in your
  calendar (creation day + 30). Render may email you.
- To end: Render > the service > **Suspend**.
- After the competition: regenerate the Novac keys, and delete `render.env`.
