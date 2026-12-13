# 0028: Saying you are the class rep, and the invite link

Date: 2026-12-13. Status: accepted by the project owner (no confirmation step, their choice).

**Context:** reps the owner has not reached should be able to use Attendanz (ADR 0013 needed a
code from the owner).

## Decision

- A student in a class with no rep can say "I'm the class rep" and is its rep at once. One rep
  per class; everyone in it sees the rep's name. A rep code still replaces them.
- The rep gets a link, `<server>/join/<dept>-<year>`, to post. The page (no sign-in) shows the
  class's name and how to get in; nothing about people. School emails join automatically;
  others sign up and wait for approval (ADR 0027).
- The page offers the app for download only when `ATTENDANZ_APP_DOWNLOAD_FILE` names a file.
- The admin removes a false rep with `scripts/rep_codes.py remove DEPT/YEAR`.

## Trade-off

Whoever claims first can mark students present, approve join requests, review selfies and see
the register until removed. There is no check that they are the rep; the class seeing the name
is the only safeguard. Revisit before a wider roll-out.

The link uses the server's address, so it breaks while the address still changes.
