"""prepared sessions (ADR 0018)

Revision ID: a41c7d9e5b02
Revises: d789cf3630e0
Create Date: 2026-12-06 23:10:00.000000

"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

# revision identifiers, used by Alembic.
revision: str = "a41c7d9e5b02"
down_revision: str | Sequence[str] | None = "d789cf3630e0"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    """Upgrade schema."""
    op.add_column(
        "sessions",
        sa.Column("prepared", sa.Boolean(), server_default=sa.text("false"), nullable=False),
    )


def downgrade() -> None:
    """Downgrade schema."""
    op.drop_column("sessions", "prepared")
