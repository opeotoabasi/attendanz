from fastapi import FastAPI

from attendanz.api import health
from attendanz.config import Settings, get_settings
from attendanz.logging import configure_logging


def create_app(settings: Settings | None = None) -> FastAPI:
    settings = settings or get_settings()
    configure_logging(settings.log_level)

    app = FastAPI(
        title="Attendanz API",
        version="0.1.0",
        # No interactive docs in production.
        docs_url=None if settings.env == "production" else "/docs",
        redoc_url=None,
        openapi_url=None if settings.env == "production" else "/openapi.json",
    )
    app.include_router(health.router)
    return app


app = create_app()
