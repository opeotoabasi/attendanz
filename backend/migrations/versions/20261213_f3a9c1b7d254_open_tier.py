"""Open sessions: a tier without fingerprint, and the phone's second key (ADR 0024).

Revision ID: f3a9c1b7d254
Revises: e7b2c9d40f18
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "f3a9c1b7d254"
down_revision: str | None = "e7b2c9d40f18"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.execute("ALTER TYPE session_tier ADD VALUE IF NOT EXISTS 'open' BEFORE 'lecture'")
    op.add_column("devices", sa.Column("open_public_key", sa.LargeBinary(), nullable=True))


def downgrade() -> None:
    # PostgreSQL cannot drop a value from an enum type: it stays, unused.
    op.execute("UPDATE sessions SET tier = 'lecture' WHERE tier = 'open'")
    op.drop_column("devices", "open_public_key")
