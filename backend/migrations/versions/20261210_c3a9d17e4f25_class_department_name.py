"""the department's full name on a class, for printed registers

Revision ID: c3a9d17e4f25
Revises: b7d2e9f4c180
Create Date: 2026-12-10 09:00:00.000000

"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

# revision identifiers, used by Alembic.
revision: str = "c3a9d17e4f25"
down_revision: str | Sequence[str] | None = "b7d2e9f4c180"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    """Upgrade schema."""
    op.add_column("classes", sa.Column("department_name", sa.String(length=150), nullable=True))


def downgrade() -> None:
    """Downgrade schema."""
    op.drop_column("classes", "department_name")
