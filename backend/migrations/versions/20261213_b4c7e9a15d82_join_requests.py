"""Join requests: students with no school email (ADR 0027).

Revision ID: b4c7e9a15d82
Revises: a8d2e6f31c70
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "b4c7e9a15d82"
down_revision: str | None = "a8d2e6f31c70"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.create_table(
        "join_requests",
        sa.Column("user_id", sa.Uuid(), nullable=False),
        sa.Column("matric_no", sa.String(64), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.ForeignKeyConstraint(["user_id"], ["users.id"], ondelete="CASCADE"),
        sa.PrimaryKeyConstraint("user_id"),
    )
    op.create_index("ix_join_requests_matric_no", "join_requests", ["matric_no"])


def downgrade() -> None:
    op.drop_table("join_requests")
