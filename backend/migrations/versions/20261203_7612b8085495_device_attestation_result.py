"""device attestation result

Revision ID: 7612b8085495
Revises: 47fdb515455f
Create Date: 2026-12-03 18:31:10.606256

"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

# revision identifiers, used by Alembic.
revision: str = "7612b8085495"
down_revision: str | Sequence[str] | None = "47fdb515455f"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    """Upgrade schema."""
    op.add_column(
        "devices",
        sa.Column(
            "trust_flags",
            postgresql.JSONB(astext_type=sa.Text()),
            server_default=sa.text("'[]'::jsonb"),
            nullable=False,
        ),
    )
    op.add_column("devices", sa.Column("security_level", sa.String(length=16), nullable=True))
    # Devices bound before attestation was checked (Phase 1) were never verified.
    op.execute("UPDATE devices SET trust_flags = '[\"device_attestation_missing\"]'::jsonb")


def downgrade() -> None:
    """Downgrade schema."""
    op.drop_column("devices", "security_level")
    op.drop_column("devices", "trust_flags")
