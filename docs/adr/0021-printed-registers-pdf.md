# 0021: Printed attendance registers (PDF)

Date: 2026-12-10. Status: accepted by the project owner.

**Context:** reps need to hand a lecturer or the department a paper register: who attended,
which class, which school and department.

## Decision

- **Made on the server, on request, never stored.** Every phone gets the same file. Only the
  class rep and assistant reps can ask for one (the same rule as the CSV).
- **One class meeting:** school, department, class, course, date and time (Nigerian time) and
  venue; the students present (S/N, matric number, name, time); those waiting for review in
  their own list, not counted; absent students if asked; totals; a line for the lecturer's
  name, signature and date; "Printed by ... on ..." and "Page x of y" at the foot.
- **A whole course:** each student's classes attended out of the classes held, and a
  percentage, for every class or from the first of this month; with `detail` the sheet of every
  class follows. Only accepted check-ins count as present.
- **The department's full name** is typed once by the rep (Manage class) because emails give
  only the code ("EEG"). Until then the code is printed. **The school's name** is a server
  setting (`ATTENDANZ_SCHOOL_NAME`, default Obafemi Awolowo University). No logo.
- **Libraries (approved 2026-12-10):** ReportLab (BSD) makes the PDF; Noto Sans (SIL Open Font
  License, bundled in `backend/src/attendanz/fonts` with its licence) is embedded, because a
  PDF's built-in fonts cannot print Yoruba names with dots under the vowels. `pypdf` reads
  the PDFs back in the tests (development only).
- **On the phone:** Save PDF (the system file picker), Share (the share sheet, through a
  FileProvider), and Print (Android's print dialog, which also offers "Save as PDF"). A shared
  or printed copy lives in the app's cache only, is deleted before the next one is made and at
  sign-out.

## Not done

How it looks on paper was checked on a screen render only, not printed.
