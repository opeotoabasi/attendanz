# The server for a host such as Render (docs/deploy-render.md). Build context: backend/.
FROM ghcr.io/astral-sh/uv:python3.12-bookworm-slim

ENV UV_COMPILE_BYTECODE=1 UV_LINK_MODE=copy UV_PYTHON_DOWNLOADS=never PYTHONUNBUFFERED=1 \
    PATH="/app/.venv/bin:$PATH"
WORKDIR /app

# Dependencies first, so a code-only change rebuilds fast.
COPY pyproject.toml uv.lock README.md ./
RUN --mount=type=cache,target=/root/.cache/uv \
    uv sync --frozen --no-dev --no-install-project

COPY alembic.ini ./
COPY migrations ./migrations
COPY src ./src
RUN --mount=type=cache,target=/root/.cache/uv uv sync --frozen --no-dev

RUN useradd --system --no-create-home attendanz && chown -R attendanz /app
USER attendanz

# Render gives the port in $PORT. Migrations run before the server starts. The host's proxy
# sits in front, so its forwarded headers are trusted. The programs are run straight from the
# virtualenv: uv itself needs a home folder for its cache, which this user does not have.
CMD ["sh", "-c", "alembic upgrade head && exec uvicorn attendanz.main:app --host 0.0.0.0 --port ${PORT:-8000} --proxy-headers --forwarded-allow-ips '*'"]
