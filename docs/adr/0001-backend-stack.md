# 0001: Backend stack is Python + FastAPI

Date: 2026-12-03. Status: accepted.

**Decision:** Python 3.12, FastAPI, Pydantic v2, SQLAlchemy 2.0, Alembic, psycopg 3,
PostgreSQL 16. Tooling: uv, pytest, ruff, mypy (strict). PyJWT for access tokens and
`cryptography` for signature checks; HMAC from the standard library.

**Why:** the project owner knows Python, FastAPI and Postgres. The main argument for
TypeScript (sharing code with the client) does not apply, because the client is Kotlin.
Python covers all the required crypto.

**Replaces:** the "TypeScript (Node) + Postgres" proposal in the first CLAUDE.md.
