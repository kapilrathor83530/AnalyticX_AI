from pathlib import Path

from pydantic_settings import BaseSettings


class Settings(BaseSettings):
    APP_NAME: str = "Analyticx AI"
    API_V1_PREFIX: str = "/api/v1"
    DATABASE_URL: str = "sqlite:///./analyticx.db"
    MYSQL_URL: str = ""
    UPLOAD_DIR: str = "./storage/uploads"
    MAX_UPLOAD_MB: int = 200
    CORS_ORIGINS: str = "http://localhost:5173,http://127.0.0.1:5173"
    CORS_ORIGIN_REGEX: str = r"^https://.*\.netlify\.app$|^https?://(localhost|127\.0\.0\.1)(:\d+)?$"

    OLLAMA_BASE_URL: str = "http://localhost:11434"
    # Qwen3 4B Instruct is the supported local default.  It is intentionally
    # a local Ollama identifier: the application never falls back to a paid API.
    DEFAULT_MODEL: str = "qwen3:4b-instruct"
    LLM_REQUEST_TIMEOUT_SECONDS: float = 120.0
    LLM_CONTEXT_TOKENS: int = 3072
    LLM_NUM_GPU: int = 0
    LLM_NUM_THREADS: int = 6
    LLM_MAX_CONCURRENT_REQUESTS: int = 1
    LLM_KEEP_ALIVE: str = "15m"
    # Tool plans are short and schema constrained; explicit reasoning tokens are
    # unnecessary on a CPU-only runtime and increase latency substantially.
    LLM_ENABLE_THINKING: bool = False

    JWT_SECRET: str = "change-me-in-production-use-a-long-random-string"
    SECRET_KEY: str = "change-me-in-production-use-a-long-random-string"
    JWT_ALGORITHM: str = "HS256"
    ACCESS_TOKEN_EXPIRE_MINUTES: int = 60 * 24

    # When True, protected endpoints require a valid Bearer token.
    REQUIRE_AUTH: bool = False
    # Optional shared token enforced for Java-to-Python internal service calls when non-empty.
    INTERNAL_SERVICE_TOKEN: str = ""
    # Optional owner API key authorizing GET /api/v1/users/admin/registry (unset => disabled / 403)
    ADMIN_API_KEY: str = ""
    # Seeded default account credentials (never displayed publicly on UI)
    DEMO_USER_EMAIL: str = "demo@analyticx.ai"
    DEMO_USER_PASSWORD: str = "analyticx123"
    DEMO_USER_NAME: str = "Kapil"

    @property
    def resolved_database_url(self) -> str:
        db_url = (self.DATABASE_URL or "").strip()
        mysql_url = (self.MYSQL_URL or "").strip()
        if db_url and db_url != "sqlite:///./analyticx.db":
            return db_url
        if mysql_url:
            return mysql_url
        return db_url or "sqlite:///./analyticx.db"

    # Optional Google OAuth Credentials
    GOOGLE_CLIENT_ID: str = ""
    GOOGLE_CLIENT_SECRET: str = ""

    # SMTP & Gmail Delivery Settings (plus HTTPS port-443 providers for Render Free tier)
    EMAIL_PROVIDER: str = "smtp"  # "smtp", "resend", "brevo", "webhook", "console", "test"
    RESEND_API_KEY: str = ""
    RESEND_FROM: str = ""
    BREVO_API_KEY: str = ""
    BREVO_FROM: str = ""
    EMAIL_WEBHOOK_URL: str = ""
    EMAIL_WEBHOOK_SECRET: str = ""
    SMTP_HOST: str = "smtp.gmail.com"
    SMTP_PORT: int = 587
    SMTP_SECURE: bool = False
    SMTP_USER: str = ""
    SMTP_PASS: str = ""
    SMTP_FROM: str = "Analyticx AI <auth@analyticx.ai>"

    # Aliases / compatibility fallback
    SMTP_USERNAME: str = ""
    SMTP_PASSWORD: str = ""
    EMAIL_FROM: str = ""
    SMTP_USE_TLS: bool = True
    SMTP_USE_SSL: bool = False
    APP_BASE_URL: str = "http://localhost:5173"

    # OTP Security Parameters
    OTP_EXPIRY_MINUTES: int = 5
    OTP_EXPIRE_MINUTES: int = 5
    OTP_MAX_ATTEMPTS: int = 5
    OTP_RESEND_COOLDOWN_SECONDS: int = 60

    @property
    def resolved_smtp_user(self) -> str:
        return (self.SMTP_USER or self.SMTP_USERNAME or "").strip()

    @property
    def resolved_smtp_pass(self) -> str:
        return (self.SMTP_PASS or self.SMTP_PASSWORD or "").strip()

    @property
    def resolved_smtp_from(self) -> str:
        if self.SMTP_FROM and self.SMTP_FROM != "Analyticx AI <auth@analyticx.ai>":
            return self.SMTP_FROM
        if self.EMAIL_FROM:
            return self.EMAIL_FROM
        if self.resolved_smtp_user:
            return f"Analyticx AI <{self.resolved_smtp_user}>"
        return self.SMTP_FROM

    @property
    def resolved_smtp_secure(self) -> bool:
        return bool(self.SMTP_SECURE or self.SMTP_USE_SSL or self.SMTP_PORT == 465)

    @property
    def resolved_otp_expiry_minutes(self) -> int:
        return self.OTP_EXPIRY_MINUTES or self.OTP_EXPIRE_MINUTES or 5

    class Config:
        env_file = (
            str(Path(__file__).resolve().parent.parent.parent / ".env"),
            str(Path(__file__).resolve().parent.parent.parent.parent / ".env"),
            ".env",
        )
        extra = "ignore"


settings = Settings()

Path(settings.UPLOAD_DIR).mkdir(parents=True, exist_ok=True)
