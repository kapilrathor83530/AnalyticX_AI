import logging
from sqlalchemy import create_engine, event
from sqlalchemy.orm import declarative_base, sessionmaker

from app.core.config import settings

logger = logging.getLogger(__name__)


def _normalize_database_url(raw_url: str) -> str:
    url = (raw_url or "").strip()
    # Render PostgreSQL connection strings may use deprecated 'postgres://' scheme
    if url.startswith("postgres://"):
        return "postgresql://" + url[len("postgres://"):]
    if url.startswith("mysql://"):
        return "mysql+pymysql://" + url[len("mysql://"):]
    if url.startswith("mysql2://"):
        return "mysql+pymysql://" + url[len("mysql2://"):]
    return url or "sqlite:///./analyticx.db"


DATABASE_URL = _normalize_database_url(settings.resolved_database_url)
is_sqlite = DATABASE_URL.startswith("sqlite")
connect_args = {
    "check_same_thread": False,
    "timeout": 30.0,
} if is_sqlite else {}

engine = create_engine(
    DATABASE_URL,
    connect_args=connect_args,
    pool_pre_ping=True,
)

if is_sqlite:
    @event.listens_for(engine, "connect")
    def set_sqlite_pragma(dbapi_connection, connection_record):
        try:
            old_isolation = dbapi_connection.isolation_level
            dbapi_connection.isolation_level = None
            cursor = dbapi_connection.cursor()
            cursor.execute("PRAGMA journal_mode=WAL;")
            cursor.execute("PRAGMA synchronous=NORMAL;")
            cursor.execute("PRAGMA busy_timeout=30000;")
            cursor.execute("PRAGMA cache_size=-64000;")
            cursor.execute("PRAGMA temp_store=MEMORY;")
            cursor.close()
            dbapi_connection.isolation_level = old_isolation
        except Exception as exc:
            logger.warning(f"Failed to set SQLite PRAGMA WAL mode: {exc}")

SessionLocal = sessionmaker(autocommit=False, autoflush=False, bind=engine)
Base = declarative_base()


def get_db():
    db = SessionLocal()
    try:
        yield db
    finally:
        db.close()
