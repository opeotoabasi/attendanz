"""Daily counters and request timings: numbers only, no personal data.

Revision ID: d5b1e8a3c7f2
Revises: c6e2f8a40b19
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "d5b1e8a3c7f2"
down_revision: str | None = "c6e2f8a40b19"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.create_table(
        "daily_counters",
        sa.Column("day", sa.Date(), nullable=False),
        sa.Column("name", sa.String(64), nullable=False),
        sa.Column("count", sa.BigInteger(), nullable=False),
        sa.PrimaryKeyConstraint("day", "name", name="pk_daily_counters"),
    )
    op.create_table(
        "request_stats",
        sa.Column("minute", sa.DateTime(timezone=True), nullable=False),
        sa.Column("route", sa.String(120), nullable=False),
        sa.Column("status_class", sa.String(3), nullable=False),
        sa.Column("count", sa.Integer(), nullable=False),
        sa.Column("total_ms", sa.BigInteger(), nullable=False),
        sa.Column("max_ms", sa.Integer(), nullable=False),
        sa.Column("le_50", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("le_100", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("le_250", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("le_500", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("le_1000", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("over_1000", sa.Integer(), nullable=False, server_default="0"),
        sa.PrimaryKeyConstraint("minute", "route", "status_class", name="pk_request_stats"),
    )


def downgrade() -> None:
    op.drop_table("request_stats")
    op.drop_table("daily_counters")
