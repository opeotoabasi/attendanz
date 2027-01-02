"""Classes taken on paper before Attendanz, entered afterwards.

Revision ID: f2c8a6b1d394
Revises: e7a3c9d4b186
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "f2c8a6b1d394"
down_revision: str | None = "e7a3c9d4b186"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.add_column(
        "sessions",
        sa.Column("on_paper", sa.Boolean(), server_default=sa.text("false"), nullable=False),
    )


def downgrade() -> None:
    op.drop_column("sessions", "on_paper")
