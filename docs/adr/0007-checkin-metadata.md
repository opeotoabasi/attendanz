# 0007: Record IP address and user agent on check-ins

Date: 2026-12-03. Status: accepted.

**Decision:** store the IP address and user agent with each check-in, for investigating
abuse such as relayed check-ins. They are personal data, so they are deleted after
**90 days**. Listed in `docs/data-inventory.md`.
