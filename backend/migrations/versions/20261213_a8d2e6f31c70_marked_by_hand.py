"""Attendance marked by hand: who, and why (ADR 0025).

Revision ID: a8d2e6f31c70
Revises: f3a9c1b7d254
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "a8d2e6f31c70"
down_revision: str | None = "f3a9c1b7d254"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.add_column("checkins", sa.Column("marked_by_id", sa.Uuid(), nullable=True))
    op.add_column("checkins", sa.Column("mark_reason", sa.String(32), nullable=True))
    op.add_column("checkins", sa.Column("mark_note", sa.String(100), nullable=True))
    op.create_foreign_key(
        "fk_checkins_marked_by_id_users",
        "checkins",
        "users",
        ["marked_by_id"],
        ["id"],
        ondelete="SET NULL",
    )


def downgrade() -> None:
    op.drop_constraint("fk_checkins_marked_by_id_users", "checkins", type_="foreignkey")
    op.drop_column("checkins", "mark_note")
    op.drop_column("checkins", "mark_reason")
    op.drop_column("checkins", "marked_by_id")
