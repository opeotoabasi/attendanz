"""timetable slots and lectures

Revision ID: 5077cc1825e7
Revises: 36c706bdd994
Create Date: 2026-12-05 18:42:43.008477

"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

# revision identifiers, used by Alembic.
revision: str = "5077cc1825e7"
down_revision: str | Sequence[str] | None = "36c706bdd994"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    """Upgrade schema."""
    op.create_table(
        "timetable_slots",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("course_id", sa.Uuid(), nullable=False),
        sa.Column("weekday", sa.Integer(), nullable=False),
        sa.Column("start_time", sa.Time(), nullable=False),
        sa.Column("end_time", sa.Time(), nullable=False),
        sa.Column("venue", sa.String(length=100), nullable=True),
        sa.ForeignKeyConstraint(
            ["course_id"],
            ["courses.id"],
            name=op.f("fk_timetable_slots_course_id_courses"),
            ondelete="CASCADE",
        ),
        sa.PrimaryKeyConstraint("id", name=op.f("pk_timetable_slots")),
    )
    op.create_index(
        op.f("ix_timetable_slots_course_id"), "timetable_slots", ["course_id"], unique=False
    )
    op.create_table(
        "lectures",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("course_id", sa.Uuid(), nullable=False),
        sa.Column("slot_id", sa.Uuid(), nullable=True),
        sa.Column("extra", sa.Boolean(), nullable=False),
        sa.Column("date", sa.Date(), nullable=False),
        sa.Column("starts_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("ends_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("venue", sa.String(length=100), nullable=True),
        sa.Column("cancelled_at", sa.DateTime(timezone=True), nullable=True),
        sa.ForeignKeyConstraint(
            ["course_id"],
            ["courses.id"],
            name=op.f("fk_lectures_course_id_courses"),
            ondelete="CASCADE",
        ),
        sa.ForeignKeyConstraint(
            ["slot_id"],
            ["timetable_slots.id"],
            name=op.f("fk_lectures_slot_id_timetable_slots"),
            ondelete="SET NULL",
        ),
        sa.PrimaryKeyConstraint("id", name=op.f("pk_lectures")),
        sa.UniqueConstraint("slot_id", "date", name=op.f("uq_lectures_slot_id")),
    )
    op.create_index(op.f("ix_lectures_course_id"), "lectures", ["course_id"], unique=False)
    op.create_index(op.f("ix_lectures_date"), "lectures", ["date"], unique=False)
    op.add_column("classes", sa.Column("semester_start", sa.Date(), nullable=True))
    op.add_column("classes", sa.Column("semester_end", sa.Date(), nullable=True))
    op.add_column("sessions", sa.Column("lecture_id", sa.Uuid(), nullable=True))
    op.create_index(op.f("ix_sessions_lecture_id"), "sessions", ["lecture_id"], unique=False)
    op.create_foreign_key(
        op.f("fk_sessions_lecture_id_lectures"),
        "sessions",
        "lectures",
        ["lecture_id"],
        ["id"],
        ondelete="SET NULL",
    )


def downgrade() -> None:
    """Downgrade schema."""
    op.drop_constraint(op.f("fk_sessions_lecture_id_lectures"), "sessions", type_="foreignkey")
    op.drop_index(op.f("ix_sessions_lecture_id"), table_name="sessions")
    op.drop_column("sessions", "lecture_id")
    op.drop_column("classes", "semester_end")
    op.drop_column("classes", "semester_start")
    op.drop_index(op.f("ix_lectures_date"), table_name="lectures")
    op.drop_index(op.f("ix_lectures_course_id"), table_name="lectures")
    op.drop_table("lectures")
    op.drop_index(op.f("ix_timetable_slots_course_id"), table_name="timetable_slots")
    op.drop_table("timetable_slots")
