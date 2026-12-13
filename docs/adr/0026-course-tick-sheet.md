# 0026: A one-sheet course register with ticks

Date: 2026-12-13. Status: accepted by the project owner.

**Context:** the department wants one sheet per course: who came, day by day. The summary and
per-class sheets of ADR 0021 stay.

## Decision

- `GET /courses/{id}/sheet.pdf` (rep and assistants): school, department, course code and
  title; every student sorted by matric number; one column per class held, a tick where
  present, blank where absent, "?" where the check-in waits for review; total and percentage;
  a line for the lecturer's signature. It is the default in the app's "Whole course" section.
- Upright for up to 8 classes, sideways for more (20 a page). Further classes carry on over
  more pages with the names repeated; more students run over pages with the headings repeated.
- A student marked by hand (ADR 0025) is ticked like any other.
- The tick is drawn as lines, so it does not depend on the reader's fonts.
