"""Wrong admin passwords, kept only to limit guessing.

Revision ID: e7a3c9d4b186
Revises: d5b1e8a3c7f2
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "e7a3c9d4b186"
down_revision: str | None = "d5b1e8a3c7f2"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.create_table(
        "admin_attempts",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("user_id", sa.Uuid(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.ForeignKeyConstraint(
            ["user_id"],
            ["users.id"],
            name=op.f("fk_admin_attempts_user_id_users"),
            ondelete="CASCADE",
        ),
        sa.PrimaryKeyConstraint("id", name=op.f("pk_admin_attempts")),
    )
    op.create_index(op.f("ix_admin_attempts_user_id"), "admin_attempts", ["user_id"], unique=False)


def downgrade() -> None:
    op.drop_index(op.f("ix_admin_attempts_user_id"), table_name="admin_attempts")
    op.drop_table("admin_attempts")
