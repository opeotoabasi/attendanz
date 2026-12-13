"""a check-in may have no phone: whoever starts a class is present (ADR 0023)

Revision ID: e7b2c9d40f18
Revises: d5f1a8c2b637
Create Date: 2026-12-12 23:10:00.000000

"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

# revision identifiers, used by Alembic.
revision: str = "e7b2c9d40f18"
down_revision: str | Sequence[str] | None = "d5f1a8c2b637"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    """Upgrade schema."""
    op.alter_column("checkins", "device_id", existing_type=sa.Uuid(), nullable=True)


def downgrade() -> None:
    """Downgrade schema. Check-ins made without a phone cannot be kept."""
    op.execute("DELETE FROM checkins WHERE device_id IS NULL")
    op.alter_column("checkins", "device_id", existing_type=sa.Uuid(), nullable=False)
