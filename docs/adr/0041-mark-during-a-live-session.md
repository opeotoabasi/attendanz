# 0041: Marking students present during a live session, iPhone users, and no reason

Date: 2027-01-02. Status: accepted (owner's choice).

## Context
Marking by hand (ADR 0025) was only offered from the register, and always needed a reason. In class the rep
finds out who cannot check in while attendance is running: most often students with iPhones, which the app
does not support yet. The owner also wants to mark someone without giving a reason.

## Decision
- The live screen's "Who's missing" list lets the rep or an assistant tap a student and mark them present,
  with a search box for name or matric number when the list is long. The mark shows at once in the count and
  on the radar, like any arrival.
- Two more reasons: "iPhone user" (first in the list) and "No reason" (last). The other reasons stay.
- With no reason, the student sees "Marked by [name]". Who marked them is always recorded; the mark is
  undoable; nobody marks themselves. All unchanged from ADR 0025.
- No database change: the reason is stored as text (`iphone`, `no_reason`), and CSV files show those words.

## Consequences
- "No reason" makes a hand mark easier to give and harder to question later. The marker's name is the only
  record of why. The register and the student's History still show every hand mark, so a lecturer can ask.
- iPhone students can be counted present today, by the rep, until a page for iPhone students exists.
