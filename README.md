# Attendanz

Phone-only attendance for university lectures. Each check-in proves the student's phone
was in the room (rotating Bluetooth token) and that the enrolled student was holding it
(hardware-backed key unlocked by fingerprint or face). No beacons or card readers.

| Folder | What |
|---|---|
| [`backend/`](backend/) | Python + FastAPI + PostgreSQL API |
| [`android/`](android/) | Kotlin Android app (from Phase 2) |
| [`docs/`](docs/) | Specs, decisions (`adr/`), threat model, personal data inventory |

Project rules and phases: [`CLAUDE.md`](CLAUDE.md).
Token and payload formats: [`docs/token-spec.md`](docs/token-spec.md).
