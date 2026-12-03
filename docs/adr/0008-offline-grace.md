# 0008: Offline check-ins must sync within 24 hours

Date: 2026-12-03. Status: accepted.

**Decision:** a queued check-in is accepted only if uploaded within 24 hours of the
session's end. It is judged against the window it claims (see `token-spec.md`), marked
`offline`, and scored lower, because the phone controls its own clock.
