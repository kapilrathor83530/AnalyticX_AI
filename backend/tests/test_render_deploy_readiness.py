from unittest.mock import MagicMock, patch
import io
from fastapi.testclient import TestClient

from app.core.config import settings
from app.database import _normalize_database_url, _prepare_engine_config
from app.main import app

client = TestClient(app)


def test_render_postgres_url_normalization():
    assert _normalize_database_url("postgres://user:pass@dpg-123.oregon-postgres.render.com/analyticx") == (
        "postgresql://user:pass@dpg-123.oregon-postgres.render.com/analyticx"
    )
    assert _normalize_database_url("sqlite:///./analyticx.db") == "sqlite:///./analyticx.db"


def test_netlify_cors_preflight_allows_netlify_domains_with_credentials():
    for origin in (
        "https://analyticx-ai.netlify.app",
        "https://deploy-preview-42--analyticx-ai.netlify.app",
    ):
        res = client.options(
            "/api/v1/auth/login",
            headers={
                "Origin": origin,
                "Access-Control-Request-Method": "POST",
                "Access-Control-Request-Headers": "content-type,authorization",
            },
        )
        assert res.status_code == 200
        assert res.headers.get("access-control-allow-origin") == origin
        assert res.headers.get("access-control-allow-credentials") == "true"


def test_resend_https_email_delivery_works_without_smtp(monkeypatch):
    monkeypatch.setattr(settings, "EMAIL_PROVIDER", "smtp")
    monkeypatch.setattr(settings, "RESEND_API_KEY", "re_test_dummy_key")
    monkeypatch.setattr(settings, "RESEND_FROM", "Analyticx AI <noreply@analyticx.ai>")
    monkeypatch.setattr(settings, "SMTP_USER", "")
    monkeypatch.setattr(settings, "SMTP_PASS", "")

    mock_resp = MagicMock()
    mock_resp.status_code = 200
    mock_resp.text = '{"id":"email_123"}'

    with patch("httpx.post", return_value=mock_resp) as post_mock:
        from app.services.email_service import EmailService

        ok = EmailService.send_otp_email("user@example.com", "654321", purpose="signup")
        assert ok is True
        post_mock.assert_called_once()
        assert post_mock.call_args.args[0] == "https://api.resend.com/emails"


def test_compat_jobs_endpoint_runs_eda_without_java_gateway():
    csv_data = b"Region,Revenue,Units\nNorth,1200,10\nSouth,850,7\nNorth,1500,12\n"
    up = client.post(
        "/api/v1/datasets/upload",
        files={"file": ("render_test.csv", io.BytesIO(csv_data), "text/csv")},
    )
    assert up.status_code == 200
    ds_id = up.json()["id"]

    sub = client.post("/api/v1/jobs", json={"datasetId": ds_id, "jobType": "EDA"})
    assert sub.status_code == 202
    job_id = sub.json()["jobId"]

    for _ in range(40):
        st = client.get(f"/api/v1/jobs/{job_id}")
        assert st.status_code == 200
        if st.json()["state"] in ("COMPLETED", "FAILED", "CANCELLED"):
            break

    res = client.get(f"/api/v1/jobs/{job_id}/result")
    assert res.status_code == 200
    assert res.json()["validated"] is True
    assert res.json()["result"]["eda"]["row_count"] == 3


def test_offline_ollama_on_render_degrades_without_500(monkeypatch):
    monkeypatch.setattr(settings, "OLLAMA_BASE_URL", "http://127.0.0.1:59999")
    csv_data = b"Category,Sales\nA,100\nB,250\n"
    up = client.post(
        "/api/v1/datasets/upload",
        files={"file": ("offline_llm.csv", io.BytesIO(csv_data), "text/csv")},
    )
    assert up.status_code == 200
    ds_id = up.json()["id"]

    q = client.post(
        "/api/v1/agents/query",
        json={"dataset_id": ds_id, "question": "Summarize Sales", "use_llm": True},
    )
    assert q.status_code == 200
    assert q.json().get("answer")

    c = client.post(
        "/api/v1/copilot/chat",
        json={
            "messages": [{"role": "user", "content": "Show dataset summary"}],
            "context": {"dataset_id": ds_id},
            "use_llm": True,
        },
    )
    assert c.status_code == 200
    assert c.json().get("answer") or c.json().get("reply")


def test_email_delivery_configured_recognizes_resend_api_key(monkeypatch):
    monkeypatch.setattr(settings, "RESEND_API_KEY", "re_test_key_123")
    monkeypatch.setattr(settings, "SMTP_USER", "")
    monkeypatch.setattr(settings, "SMTP_PASS", "")

    res = client.get("/api/v1/auth/oauth/google/config")
    assert res.status_code == 200
    assert res.json()["email_delivery_configured"] is True


def test_mysql_url_normalization_and_ddl_compilation():
    url, connect_args, engine_kwargs = _prepare_engine_config(
        "mysql://user:pass@mysql-host.example.com:25060/analyticx?ssl-mode=REQUIRED"
    )
    assert url == "mysql+pymysql://user:pass@mysql-host.example.com:25060/analyticx"
    assert connect_args == {"ssl": {}}
    assert engine_kwargs.get("pool_recycle") == 280

    from sqlalchemy.dialects import mysql
    from sqlalchemy.schema import CreateTable
    from app.database import Base

    assert len(Base.metadata.tables) >= 16
    for tbl in Base.metadata.tables.values():
        ddl = str(CreateTable(tbl).compile(dialect=mysql.dialect()))
        assert "CREATE TABLE" in ddl


def test_admin_user_registry_security_and_count(monkeypatch):
    # Disabled when ADMIN_API_KEY is unset
    monkeypatch.setattr(settings, "ADMIN_API_KEY", "")
    res_unconfigured = client.get("/api/v1/users/admin/registry")
    assert res_unconfigured.status_code == 403

    # Wrong key rejected
    monkeypatch.setattr(settings, "ADMIN_API_KEY", "super-secret-admin-key")
    res_bad = client.get("/api/v1/users/admin/registry", headers={"X-Admin-Key": "wrong"})
    assert res_bad.status_code == 403

    # Valid admin key returns user counts and emails without exposing plaintext/raw hashes
    res_ok = client.get("/api/v1/users/admin/registry", headers={"X-Admin-Key": "super-secret-admin-key"})
    assert res_ok.status_code == 200
    body = res_ok.json()
    assert body["total_registered_users"] >= 1
    assert any(u["email"] == settings.DEMO_USER_EMAIL and u["has_password"] is True for u in body["users"])
    raw_text = str(body)
    assert "analyticx123" not in raw_text
    assert "pbkdf2_sha256$" not in raw_text
