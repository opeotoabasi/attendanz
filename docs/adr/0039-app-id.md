# 0039: The app id is ng.com.attendanz.app

Date: 2027-01-02. Status: accepted (owner chose it).

## Context
The app id `dev.attendanz.app` was a placeholder. Once an app is on Google Play its id can never
change, and Google sign-in and Play signing both tie to it. The owner owns attendanz.com.ng.

## Decision
- `applicationId` is `ng.com.attendanz.app`; the test and pilot builds add `.debug`, so they are
  `ng.com.attendanz.app.debug`.
- The Kotlin namespace stays `dev.attendanz.app`. It is only the name of the code's packages,
  not seen by anyone, and renaming every file would change nothing for users.
- The server's default `ATTENDANZ_APP_PACKAGE` (the app the email's "Use this code" button opens)
  is `ng.com.attendanz.app.debug`, matching the pilot build. A Play release would need
  `ng.com.attendanz.app`.

## Consequences
- Android treats it as a different app: a phone with the old `dev.attendanz.app.debug` keeps it
  beside the new one, with its own sign-in and data. The old one can be uninstalled.
- Anyone who installed from the GitHub download made before this change has the old id and will
  not update to new builds; they must install the new APK once.
- Until a phone has the new build, the email's "Use this code" button opens nothing there.
- If `ATTENDANZ_APP_PACKAGE` is set on Render, it must be changed to match.
- Firebase, when set up, needs an Android app with the new id (ADR 0022).
