# Manual test: opening, session timer, notices

Two Android phones: **R** (class rep) and **S** (student in the same class).

| # | Do | Expect | Result |
|---|---|---|---|
| 1 | Open the app after closing it fully | The radar goes round once, finds students and ticks them, then the app; no jump in colour from the first icon | |
| 2 | Same with Android's "Remove animations" on | Only the name, then the app | |
| 3 | Every screen on a phone with a camera hole | Nothing sits under the camera or the clock | |
| 4 | R: Start, turn the dial slowly, then fast past the top | The knob follows the finger, the phone ticks each minute, it stops at 60 and at 1 | |
| 5 | R: drag from the middle of the dial | The page scrolls; the time does not change | |
| 6 | R: start with 2 minutes | Live screen counts down; the orange edge runs down; S's Today shows the same time left (within 2 s) | |
| 7 | R: "+5 min" | The ring sweeps back up; S's Today agrees after it is reopened | |
| 8 | R: start with 1 minute and wait | The last 30 s turn orange; then "Time is up." with the count; Bluetooth and sound stop | |
| 9 | S: check in just after it closed, from a token heard before | Recorded, to be reviewed | |
| 10 | R in aeroplane mode with Bluetooth on: start a prepared lecture, 2 minutes, "+5 min", wait, reconnect | Closes by itself; the register shows it after reconnecting | |

Notices (needs the Firebase project, ADR 0022):

| # | Do | Expect | Result |
|---|---|---|---|
| 11 | S: "Notify me" on Today, allow | The card goes; the switch in Me is on | |
| 12 | R starts a session; S's phone is locked | "… is open" with a countdown, within a few seconds | |
| 13 | S: press **Check in** | The app opens on the check-in page, already listening, without the opening radar | |
| 14 | Same with S's app swiped away, and after 30 minutes idle | The same. Write down the phone model if it is late or missing | |
| 15 | Leave the notice until the session closes | It goes away by itself | |
| 16 | S: turn the switch off, R starts another | No notice | |
| 17 | S signs out, R starts another | No notice | |
