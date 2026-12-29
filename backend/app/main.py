from contextlib import asynccontextmanager
from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
from slowapi import _rate_limit_exceeded_handler
from slowapi.errors import RateLimitExceeded

from app.api import health
from app.api.v1 import (
    agents as agents_router,
    analytics as analytics_router,
    auth as auth_router,
    context as context_router,
    copilot as copilot_router,
    dashboards as dashboards_router,
    datasets as datasets_router,
    forecasting as forecasting_router,
    llm as llm_router,
    reports as reports_router,
    simulation as simulation_router,
    tasks as tasks_router,
    users as users_router,
    visualizations as visualizations_router,
    workspaces as workspaces_router,
    ws as ws_router,
    project_insights as project_insights_router,
)
from app.api.v1 import notifications as notifications_router
from app.core.config import settings
from app.core.rate_limit import limiter
from app.database import Base, engine
from app.models import (  # noqa: F401
    Dashboard, DashboardConversation, DashboardChatMessage, Dataset, ForecastRun, Notification, Scenario, Transformation,
    User, EmailOtpChallenge, Widget, Workspace, ProjectAnalysisRun, ProjectInsight, ReportRecord, UserActivity,
)

Base.metadata.create_all(bind=engine)

def _migrate_db_columns():
    from sqlalchemy import inspect as sa_inspect, text
    try:
        inspector = sa_inspect(engine)
        existing_tables = set(inspector.get_table_names())
        dialect = engine.dialect.name
        bool_false = "FALSE" if dialect == "postgresql" else "0"
        blob_type = "LONGBLOB" if dialect == "mysql" else ("BYTEA" if dialect == "postgresql" else "BLOB")

        with engine.connect() as conn:
            if "users" in existing_tables:
                u_existing = {col["name"] for col in inspector.get_columns("users")}
                user_cols = [
                    ("google_sub", "VARCHAR(255)"),
                    ("email_verified", f"BOOLEAN DEFAULT {bool_false}"),
                    ("auth_provider", "VARCHAR(64) DEFAULT 'password'"),
                    ("account_status", "VARCHAR(32) DEFAULT 'active'"),
                    ("profile_image_url", "VARCHAR(255)"),
                    ("last_login_method", "VARCHAR(64)"),
                    ("last_login_ip", "VARCHAR(64)"),
                    ("timezone", "VARCHAR(64) DEFAULT 'UTC'"),
                    ("preferred_language", "VARCHAR(32) DEFAULT 'en'"),
                    ("two_factor_enabled", f"BOOLEAN DEFAULT {bool_false}"),
                    ("two_factor_secret", "VARCHAR(64)"),
                    ("two_factor_method", "VARCHAR(32) DEFAULT 'totp'"),
                ]
                for col_name, col_type in user_cols:
                    if col_name not in u_existing:
                        conn.execute(text(f"ALTER TABLE users ADD COLUMN {col_name} {col_type}"))

            if "email_otp_challenges" in existing_tables:
                otp_existing = {col["name"] for col in inspector.get_columns("email_otp_challenges")}
                otp_cols = [
                    ("status", "VARCHAR(32) DEFAULT 'pending'"),
                    ("ip_address", "VARCHAR(64)"),
                ]
                for col_name, col_type in otp_cols:
                    if col_name not in otp_existing:
                        conn.execute(text(f"ALTER TABLE email_otp_challenges ADD COLUMN {col_name} {col_type}"))

            if "datasets" in existing_tables:
                d_existing = {col["name"] for col in inspector.get_columns("datasets")}
                if "file_content_zlib" not in d_existing:
                    conn.execute(text(f"ALTER TABLE datasets ADD COLUMN file_content_zlib {blob_type}"))

            conn.commit()
    except Exception:
        pass

_migrate_db_columns()


@asynccontextmanager
async def lifespan(app: FastAPI):
    from app.database import SessionLocal
    from app.repositories import user_repo
    from app.core.security import hash_password
    db = SessionLocal()
    try:
        seed_email = (settings.DEMO_USER_EMAIL or "").strip().lower()
        seed_password = settings.DEMO_USER_PASSWORD or ""
        if seed_email and seed_password:
            user = user_repo.get_by_email(db, seed_email)
            if not user:
                user = user_repo.create(
                    db,
                    email=seed_email,
                    hashed_password=hash_password(seed_password),
                    full_name=settings.DEMO_USER_NAME or "Kapil",
                )
                user.is_verified = True
                user.email_verified = True
                db.commit()
            else:
                user.full_name = settings.DEMO_USER_NAME or user.full_name or "Kapil"
                user.is_verified = True
                user.email_verified = True
                db.commit()

        # Check and migrate SQLite forecast_runs and users columns if missing
        if engine.dialect.name == "sqlite":
            try:
                from sqlalchemy import text
                with engine.connect() as conn:
                    # Migrate users table columns if missing
                    u_info = conn.execute(text("PRAGMA table_info(users)")).fetchall()
                    u_existing = {row[1] for row in u_info}
                    if "google_sub" not in u_existing:
                        conn.execute(text("ALTER TABLE users ADD COLUMN google_sub VARCHAR(255)"))
                        try:
                            conn.execute(text("CREATE UNIQUE INDEX IF NOT EXISTS ix_users_google_sub ON users(google_sub)"))
                        except Exception:
                            pass

                    info = conn.execute(text("PRAGMA table_info(forecast_runs)")).fetchall()
                    existing_cols = {row[1] for row in info}
                    new_cols = [
                        ('group_dimension', 'TEXT'),
                        ('group_value', 'TEXT'),
                        ('candidate_models', 'JSON'),
                        ('backtest_results', 'JSON'),
                        ('confidence_intervals', 'JSON'),
                        ('scenarios', 'JSON'),
                        ('insights', 'JSON'),
                        ('data_validation', 'JSON'),
                        ('training_time_ms', 'REAL'),
                    ]
                    for col_name, col_type in new_cols:
                        if col_name not in existing_cols:
                            conn.execute(text(f"ALTER TABLE forecast_runs ADD COLUMN {col_name} {col_type}"))
                    conn.commit()
            except Exception:
                pass
    except Exception:
        pass
    finally:
        db.close()
    yield


app = FastAPI(title=settings.APP_NAME, lifespan=lifespan)
app.state.limiter = limiter
app.add_exception_handler(RateLimitExceeded, _rate_limit_exceeded_handler)

raw_origins = [o.strip().rstrip("/") for o in settings.CORS_ORIGINS.split(",") if o.strip()]
has_wildcard = "*" in raw_origins
origins = [o for o in raw_origins if o != "*"]
origin_regex = r"^https?://.*$" if has_wildcard else (settings.CORS_ORIGIN_REGEX or None)
app.add_middleware(
    CORSMiddleware,
    allow_origins=origins,
    allow_origin_regex=origin_regex,
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)


@app.middleware("http")
async def verify_internal_service_token(request, call_next):
    configured_token = (settings.INTERNAL_SERVICE_TOKEN or "").strip()
    if configured_token:
        path = request.url.path or ""
        is_health_probe = path in ("/", "/health", "/api/v1/health", "/api/health", "/docs", "/openapi.json")
        if not is_health_probe:
            provided = request.headers.get("X-Internal-Service-Token", "").strip()
            if provided != configured_token:
                from fastapi.responses import JSONResponse
                return JSONResponse(status_code=403, content={"detail": "Forbidden: invalid internal service token"})
    return await call_next(request)

for r in [
    health.router, auth_router.router, users_router.router, workspaces_router.router, datasets_router.router,
    dashboards_router.router, visualizations_router.router, llm_router.router,
    agents_router.router, analytics_router.router, forecasting_router.router,
    simulation_router.router, reports_router.router, notifications_router.router,
    tasks_router.router, tasks_router.jobs_router, ws_router.router, copilot_router.router, context_router.router,
    project_insights_router.router,
]:
    app.include_router(r, prefix=settings.API_V1_PREFIX)
    # Also support /api/* alias for standard routing conventions
    app.include_router(r, prefix="/api")


@app.get("/")
def root():
    return {"name": settings.APP_NAME, "status": "ok"}


@app.get("/health", tags=["health"])
def root_health_check():
    return {"status": "ok", "app": settings.APP_NAME}
