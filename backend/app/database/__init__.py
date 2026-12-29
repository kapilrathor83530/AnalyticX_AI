from collections.abc import Generator
import logging
from urllib.parse import parse_qsl, urlencode, urlparse, urlunparse

from sqlalchemy import create_engine, event
from sqlalchemy.orm import DeclarativeBase, Session, sessionmaker

from app.core.config import settings

logger = logging.getLogger(__name__)


def _normalize_database_url(raw_url: str) -> str:
    url = (raw_url or "").strip()
    # Render Managed PostgreSQL connection strings may use 'postgres://'
    if url.startswith("postgres://"):
        return "postgresql://" + url[len("postgres://"):]
    # Cloud MySQL providers commonly supply 'mysql://' or 'mysql2://'
    if url.startswith("mysql://"):
        return "mysql+pymysql://" + url[len("mysql://"):]
    if url.startswith("mysql2://"):
        return "mysql+pymysql://" + url[len("mysql2://"):]
    return url or "sqlite:///./analyticx.db"


def _prepare_engine_config(raw_url: str) -> tuple[str, dict, dict]:
    """Normalizes database URLs and builds dialect-safe connect_args and pool options."""
    url = _normalize_database_url(raw_url)
    if url.startswith("sqlite"):
        return url, {"check_same_thread": False, "timeout": 30.0}, {}

    connect_args: dict = {}
    if url.startswith("mysql+pymysql://"):
        parsed = urlparse(url)
        query_pairs = parse_qsl(parsed.query, keep_blank_values=True)
        filtered_pairs = []
        wants_ssl = False
        for key, val in query_pairs:
            lowered = key.lower()
            if lowered in ("ssl-mode", "sslmode"):
                if val.strip().upper() not in ("", "DISABLED", "DISABLE", "FALSE", "0"):
                    wants_ssl = True
                continue
            if lowered == "ssl" and val.strip().lower() in ("true", "1", "required"):
                wants_ssl = True
                continue
            filtered_pairs.append((key, val))
        if wants_ssl:
            connect_args["ssl"] = {}
        if len(filtered_pairs) != len(query_pairs):
            url = urlunparse(parsed._replace(query=urlencode(filtered_pairs)))

    return url, connect_args, {"pool_recycle": 280}


class Base(DeclarativeBase):
    pass


DATABASE_URL, connect_args, _engine_kwargs = _prepare_engine_config(settings.resolved_database_url)
is_sqlite = DATABASE_URL.startswith("sqlite")
engine = create_engine(DATABASE_URL, connect_args=connect_args, pool_pre_ping=True, **_engine_kwargs)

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


def get_db() -> Generator[Session, None, None]:
    db = SessionLocal()
    try:
        yield db
    finally:
        db.close()
