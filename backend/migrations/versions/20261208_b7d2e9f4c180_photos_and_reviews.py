"""photos, selfies and reviews (ADR 0020)

Revision ID: b7d2e9f4c180
Revises: a41c7d9e5b02
Create Date: 2026-12-08 09:00:00.000000

"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

# revision identifiers, used by Alembic.
revision: str = "b7d2e9f4c180"
down_revision: str | Sequence[str] | None = "a41c7d9e5b02"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    """Upgrade schema."""
    op.execute("ALTER TYPE checkin_status ADD VALUE IF NOT EXISTS 'rejected'")
    op.create_unique_constraint("uq_reviews_checkin_id", "reviews", ["checkin_id", "reviewer_id"])
    op.create_table(
        "selfies",
        sa.Column("checkin_id", sa.Uuid(), nullable=False),
        sa.Column("data_enc", sa.LargeBinary(), nullable=False),
        sa.Column("gesture", sa.String(length=32), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.ForeignKeyConstraint(
            ["checkin_id"],
            ["checkins.id"],
            name=op.f("fk_selfies_checkin_id_checkins"),
            ondelete="CASCADE",
        ),
        sa.PrimaryKeyConstraint("checkin_id", name=op.f("pk_selfies")),
    )
    op.create_index(op.f("ix_selfies_created_at"), "selfies", ["created_at"])
    status = postgresql.ENUM("pending", "approved", "rejected", name="photo_status")
    op.create_table(
        "enrolment_photos",
        sa.Column("user_id", sa.Uuid(), nullable=False),
        sa.Column("data_enc", sa.LargeBinary(), nullable=True),
        sa.Column("status", status, nullable=False),
        sa.Column("submitted_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("decided_by", sa.Uuid(), nullable=True),
        sa.Column("decided_at", sa.DateTime(timezone=True), nullable=True),
        sa.ForeignKeyConstraint(
            ["user_id"],
            ["users.id"],
            name=op.f("fk_enrolment_photos_user_id_users"),
            ondelete="CASCADE",
        ),
        sa.ForeignKeyConstraint(
            ["decided_by"],
            ["users.id"],
            name=op.f("fk_enrolment_photos_decided_by_users"),
            ondelete="SET NULL",
        ),
        sa.PrimaryKeyConstraint("user_id", name=op.f("pk_enrolment_photos")),
    )


def downgrade() -> None:
    """Downgrade schema. Postgres cannot remove an enum value, so 'rejected' stays."""
    op.drop_table("enrolment_photos")
    op.execute("DROP TYPE photo_status")
    op.drop_index(op.f("ix_selfies_created_at"), table_name="selfies")
    op.drop_table("selfies")
    op.drop_constraint("uq_reviews_checkin_id", "reviews", type_="unique")
    op.execute("UPDATE checkins SET status = 'pending_review' WHERE status = 'rejected'")
