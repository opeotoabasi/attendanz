"""classes rep codes course students

Revision ID: 36c706bdd994
Revises: 0e82b739f00a
Create Date: 2026-12-05 18:36:30.188665

"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

# revision identifiers, used by Alembic.
revision: str = "36c706bdd994"
down_revision: str | Sequence[str] | None = "0e82b739f00a"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    """Upgrade schema.

    Courses now belong to classes (ADR 0013). Courses made before this (development data
    only: nothing has been deployed) cannot be given a class, so they are deleted with
    their sessions and check-ins.
    """
    op.execute("DELETE FROM courses")
    op.create_table(
        "classes",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("dept", sa.String(length=8), nullable=False),
        sa.Column("entry_year", sa.Integer(), nullable=False),
        sa.Column("name", sa.String(length=100), nullable=False),
        sa.Column(
            "created_at",
            sa.DateTime(timezone=True),
            server_default=sa.text("now()"),
            nullable=False,
        ),
        sa.PrimaryKeyConstraint("id", name=op.f("pk_classes")),
        sa.UniqueConstraint("dept", "entry_year", name=op.f("uq_classes_dept")),
    )
    op.create_table(
        "class_roles",
        sa.Column("class_id", sa.Uuid(), nullable=False),
        sa.Column("user_id", sa.Uuid(), nullable=False),
        sa.Column("role", sa.Enum("rep", "assistant", name="class_role"), nullable=False),
        sa.Column(
            "added_at", sa.DateTime(timezone=True), server_default=sa.text("now()"), nullable=False
        ),
        sa.ForeignKeyConstraint(
            ["class_id"],
            ["classes.id"],
            name=op.f("fk_class_roles_class_id_classes"),
            ondelete="CASCADE",
        ),
        sa.ForeignKeyConstraint(
            ["user_id"], ["users.id"], name=op.f("fk_class_roles_user_id_users"), ondelete="CASCADE"
        ),
        sa.PrimaryKeyConstraint("class_id", "user_id", name=op.f("pk_class_roles")),
    )
    op.create_index(op.f("ix_class_roles_user_id"), "class_roles", ["user_id"], unique=False)
    op.create_index(
        "uq_class_roles_one_rep",
        "class_roles",
        ["class_id"],
        unique=True,
        postgresql_where=sa.text("role = 'rep'"),
    )
    op.create_table(
        "rep_code_attempts",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("user_id", sa.Uuid(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.ForeignKeyConstraint(
            ["user_id"],
            ["users.id"],
            name=op.f("fk_rep_code_attempts_user_id_users"),
            ondelete="CASCADE",
        ),
        sa.PrimaryKeyConstraint("id", name=op.f("pk_rep_code_attempts")),
    )
    op.create_index(
        op.f("ix_rep_code_attempts_user_id"), "rep_code_attempts", ["user_id"], unique=False
    )
    op.create_table(
        "rep_codes",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("dept", sa.String(length=8), nullable=False),
        sa.Column("entry_year", sa.Integer(), nullable=False),
        sa.Column("code_hash", sa.LargeBinary(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("expires_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("used_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("used_by", sa.Uuid(), nullable=True),
        sa.Column("revoked_at", sa.DateTime(timezone=True), nullable=True),
        sa.ForeignKeyConstraint(
            ["used_by"], ["users.id"], name=op.f("fk_rep_codes_used_by_users"), ondelete="SET NULL"
        ),
        sa.PrimaryKeyConstraint("id", name=op.f("pk_rep_codes")),
        sa.UniqueConstraint("code_hash", name=op.f("uq_rep_codes_code_hash")),
    )
    op.create_table(
        "course_students",
        sa.Column("course_id", sa.Uuid(), nullable=False),
        sa.Column("user_id", sa.Uuid(), nullable=False),
        sa.Column("kind", sa.Enum("extra", "excluded", name="course_student_kind"), nullable=False),
        sa.Column(
            "added_at", sa.DateTime(timezone=True), server_default=sa.text("now()"), nullable=False
        ),
        sa.ForeignKeyConstraint(
            ["course_id"],
            ["courses.id"],
            name=op.f("fk_course_students_course_id_courses"),
            ondelete="CASCADE",
        ),
        sa.ForeignKeyConstraint(
            ["user_id"],
            ["users.id"],
            name=op.f("fk_course_students_user_id_users"),
            ondelete="CASCADE",
        ),
        sa.PrimaryKeyConstraint("course_id", "user_id", name=op.f("pk_course_students")),
    )
    op.create_index(
        op.f("ix_course_students_user_id"), "course_students", ["user_id"], unique=False
    )
    op.drop_index(op.f("ix_course_members_user_id"), table_name="course_members")
    op.drop_table("course_members")
    op.execute("DROP TYPE member_role")
    op.drop_index(op.f("ix_course_invites_email"), table_name="course_invites")
    op.drop_table("course_invites")
    op.add_column("courses", sa.Column("class_id", sa.Uuid(), nullable=False))
    op.create_index(op.f("ix_courses_class_id"), "courses", ["class_id"], unique=False)
    op.create_unique_constraint(op.f("uq_courses_class_id"), "courses", ["class_id", "code"])
    op.create_foreign_key(
        op.f("fk_courses_class_id_classes"),
        "courses",
        "classes",
        ["class_id"],
        ["id"],
        ondelete="CASCADE",
    )
    op.drop_column("sessions", "confirmed")
    op.add_column("users", sa.Column("dept", sa.String(length=8), nullable=True))
    op.add_column("users", sa.Column("entry_year", sa.Integer(), nullable=True))
    # Students' class from the matric number derived from their email (ADR 0002 update).
    op.execute(
        "UPDATE users SET dept = split_part(matric_no, '/', 1), "
        "entry_year = split_part(matric_no, '/', 2)::int "
        "WHERE role = 'student' AND matric_no ~ '^[A-Z]{3}/[0-9]{4}/'"
    )


def downgrade() -> None:
    """Downgrade schema."""
    op.drop_column("users", "entry_year")
    op.drop_column("users", "dept")
    op.add_column(
        "sessions", sa.Column("confirmed", sa.BOOLEAN(), server_default=sa.true(), nullable=False)
    )
    op.drop_constraint(op.f("fk_courses_class_id_classes"), "courses", type_="foreignkey")
    op.drop_constraint(op.f("uq_courses_class_id"), "courses", type_="unique")
    op.drop_index(op.f("ix_courses_class_id"), table_name="courses")
    op.drop_column("courses", "class_id")
    op.create_table(
        "course_invites",
        sa.Column("id", sa.UUID(), autoincrement=False, nullable=False),
        sa.Column("course_id", sa.UUID(), autoincrement=False, nullable=False),
        sa.Column("email", sa.VARCHAR(length=320), autoincrement=False, nullable=False),
        sa.Column("invited_by", sa.UUID(), autoincrement=False, nullable=False),
        sa.Column(
            "created_at",
            postgresql.TIMESTAMP(timezone=True),
            server_default=sa.text("now()"),
            autoincrement=False,
            nullable=False,
        ),
        sa.Column(
            "accepted_at", postgresql.TIMESTAMP(timezone=True), autoincrement=False, nullable=True
        ),
        sa.ForeignKeyConstraint(
            ["course_id"],
            ["courses.id"],
            name=op.f("fk_course_invites_course_id_courses"),
            ondelete="CASCADE",
        ),
        sa.ForeignKeyConstraint(
            ["invited_by"], ["users.id"], name=op.f("fk_course_invites_invited_by_users")
        ),
        sa.PrimaryKeyConstraint("id", name=op.f("pk_course_invites")),
        sa.UniqueConstraint(
            "course_id",
            "email",
            name=op.f("uq_course_invites_course_id"),
            postgresql_include=[],
            postgresql_nulls_not_distinct=False,
        ),
    )
    op.create_index(op.f("ix_course_invites_email"), "course_invites", ["email"], unique=False)
    op.create_table(
        "course_members",
        sa.Column("course_id", sa.UUID(), autoincrement=False, nullable=False),
        sa.Column("user_id", sa.UUID(), autoincrement=False, nullable=False),
        sa.Column(
            "role",
            postgresql.ENUM("student", "class_rep", "lecturer", name="member_role"),
            autoincrement=False,
            nullable=False,
        ),
        sa.Column("confirmed", sa.BOOLEAN(), autoincrement=False, nullable=False),
        sa.Column(
            "added_at",
            postgresql.TIMESTAMP(timezone=True),
            server_default=sa.text("now()"),
            autoincrement=False,
            nullable=False,
        ),
        sa.ForeignKeyConstraint(
            ["course_id"],
            ["courses.id"],
            name=op.f("fk_course_members_course_id_courses"),
            ondelete="CASCADE",
        ),
        sa.ForeignKeyConstraint(
            ["user_id"],
            ["users.id"],
            name=op.f("fk_course_members_user_id_users"),
            ondelete="CASCADE",
        ),
        sa.PrimaryKeyConstraint("course_id", "user_id", name=op.f("pk_course_members")),
    )
    op.create_index(op.f("ix_course_members_user_id"), "course_members", ["user_id"], unique=False)
    op.drop_index(op.f("ix_course_students_user_id"), table_name="course_students")
    op.drop_table("course_students")
    op.drop_table("rep_codes")
    op.drop_index(op.f("ix_rep_code_attempts_user_id"), table_name="rep_code_attempts")
    op.drop_table("rep_code_attempts")
    op.drop_index(
        "uq_class_roles_one_rep", table_name="class_roles", postgresql_where=sa.text("role = 'rep'")
    )
    op.drop_index(op.f("ix_class_roles_user_id"), table_name="class_roles")
    op.drop_table("class_roles")
    op.drop_table("classes")
    op.execute("DROP TYPE class_role")
    op.execute("DROP TYPE course_student_kind")
