"""proven signals on check-ins (token-spec v3, ADR 0015)

Older check-ins carried one token for their claimed signals, so the room signals they
claimed (all but gps) count as proven unless the token failed.

Revision ID: d789cf3630e0
Revises: 5077cc1825e7
Create Date: 2026-12-06 20:21:50.285130

"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

# revision identifiers, used by Alembic.
revision: str = "d789cf3630e0"
down_revision: str | Sequence[str] | None = "5077cc1825e7"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    """Upgrade schema."""
    op.add_column(
        "checkins",
        sa.Column("proven_signals", postgresql.JSONB(astext_type=sa.Text()), nullable=True),
    )
    op.execute(
        """
        UPDATE checkins SET proven_signals = CASE
            WHEN flags ?| array['token_mismatch', 'stale_token', 'window_outside_session']
                THEN '[]'::jsonb
            ELSE signals - 'gps'
        END
        """
    )
    op.alter_column("checkins", "proven_signals", nullable=False)


def downgrade() -> None:
    """Downgrade schema."""
    op.drop_column("checkins", "proven_signals")
