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


def test_dataset_persists_compressed_content_and_recovers_after_disk_wipe():
    from pathlib import Path

    csv_data = b"Region,Sales,Units\nNorth,5000,20\nSouth,3200,14\n"
    up = client.post(
        "/api/v1/datasets/upload",
        files={"file": ("persist_check.csv", io.BytesIO(csv_data), "text/csv")},
    )
    assert up.status_code == 200
    ds_id = up.json()["id"]

    # Simulate ephemeral container restart wiping storage/uploads/ file on disk
    from app.database import SessionLocal
    from app.models.dataset import Dataset

    db = SessionLocal()
    try:
        ds = db.query(Dataset).filter(Dataset.id == ds_id).first()
        assert ds is not None
        assert ds.file_content_zlib is not None
        Path(ds.stored_path).unlink(missing_ok=True)
        assert not Path(ds.stored_path).exists()
    finally:
        db.close()

    # Preview/EDA transparently restores file from DB backup and serves real data
    prev = client.get(f"/api/v1/datasets/{ds_id}/preview")
    assert prev.status_code == 200
    assert prev.json()["total_rows"] == 2

    client.delete(f"/api/v1/datasets/{ds_id}")


def test_brevo_and_webhook_https_email_delivery_work_without_smtp(monkeypatch):
    from app.services.email_service import EmailService

    # 1. Brevo HTTPS API
    monkeypatch.setattr(settings, "EMAIL_PROVIDER", "smtp")
    monkeypatch.setattr(settings, "RESEND_API_KEY", "")
    monkeypatch.setattr(settings, "BREVO_API_KEY", "xkeysib-test-123")
    monkeypatch.setattr(settings, "BREVO_FROM", "sender@example.com")
    monkeypatch.setattr(settings, "EMAIL_WEBHOOK_URL", "")
    monkeypatch.setattr(settings, "SMTP_USER", "")
    monkeypatch.setattr(settings, "SMTP_PASS", "")
    assert EmailService.is_configured() is True

    mock_resp = MagicMock()
    mock_resp.status_code = 201
    mock_resp.text = '{"messageId":"brevo_1"}'
    with patch("httpx.post", return_value=mock_resp) as post_mock:
        assert EmailService.send_otp_email("u@example.com", "112233", purpose="login") is True
        assert post_mock.call_args.args[0] == "https://api.brevo.com/v3/smtp/email"

    # 2. Custom HTTPS Webhook (e.g. Google Apps Script Gmail relay)
    monkeypatch.setattr(settings, "BREVO_API_KEY", "")
    monkeypatch.setattr(settings, "EMAIL_WEBHOOK_URL", "https://script.google.com/macros/s/test/exec")
    monkeypatch.setattr(settings, "EMAIL_WEBHOOK_SECRET", "hook-secret")
    assert EmailService.is_configured() is True

    mock_resp2 = MagicMock()
    mock_resp2.status_code = 200
    mock_resp2.text = '{"ok":true}'
    with patch("httpx.post", return_value=mock_resp2) as hook_mock:
        assert EmailService.send_otp_email("u@example.com", "445566", purpose="login") is True
        assert hook_mock.call_args.args[0] == "https://script.google.com/macros/s/test/exec"


def test_two_factor_totp_lifecycle_across_password_and_google(monkeypatch):
    import uuid
    from app.core.two_factor import totp_at

    uid = uuid.uuid4().hex[:8]
    email = f"totp_{uid}@example.com"
    pwd = "Strong2FAPassword!"

    reg = client.post("/api/v1/auth/register", json={"email": email, "password": pwd, "full_name": "2FA Tester"})
    assert reg.status_code == 201
    tok = reg.json()["access_token"]
    hdrs = {"Authorization": f"Bearer {tok}"}

    # 1. Setup 2FA generates secret + inline SVG QR without external calls
    setup = client.post("/api/v1/auth/2fa/setup", headers=hdrs)
    assert setup.status_code == 200
    secret = setup.json()["secret"]
    assert setup.json()["qr_svg_data_uri"].startswith("data:image/svg+xml;base64,")

    # 2. Wrong TOTP cannot enable 2FA
    bad_confirm = client.post("/api/v1/auth/2fa/confirm", headers=hdrs, json={"code": "000000" if totp_at(secret) != "000000" else "999999"})
    assert bad_confirm.status_code == 400

    # 3. Valid TOTP enables 2FA
    ok_confirm = client.post("/api/v1/auth/2fa/confirm", headers=hdrs, json={"code": totp_at(secret)})
    assert ok_confirm.status_code == 200
    assert ok_confirm.json()["enabled"] is True
    assert "two_factor_secret" not in ok_confirm.json()["user"]

    # 4. Subsequent password login requires 2FA challenge (no access_token yet)
    login_res = client.post("/api/v1/auth/login", json={"email": email, "password": pwd})
    assert login_res.status_code == 200
    login_body = login_res.json()
    assert login_body["two_factor_required"] is True
    assert "access_token" not in login_body
    challenge_token = login_body["challenge_token"]

    # Pending 2FA token cannot access protected routes directly
    assert client.get("/api/v1/auth/me", headers={"Authorization": f"Bearer {challenge_token}"}).status_code == 401

    # 5. Completing /2fa/verify issues real session JWT
    verify_res = client.post("/api/v1/auth/2fa/verify", json={"challenge_token": challenge_token, "code": totp_at(secret)})
    assert verify_res.status_code == 200
    new_tok = verify_res.json()["access_token"]
    assert client.get("/api/v1/auth/me", headers={"Authorization": f"Bearer {new_tok}"}).status_code == 200

    # 6. Google OAuth for a 2FA-enabled account also enforces 2-Step Verification challenge
    monkeypatch.setattr(settings, "GOOGLE_CLIENT_ID", "test-client-id")
    monkeypatch.setattr(settings, "GOOGLE_CLIENT_SECRET", "test-client-secret")
    from app.database import SessionLocal
    from app.models.user import User
    db = SessionLocal()
    try:
        u = db.query(User).filter(User.email == email).first()
        u.google_sub = f"sub_{uid}"
        db.commit()
    finally:
        db.close()

    with patch(
        "google.oauth2.id_token.verify_oauth2_token",
        return_value={"iss": "https://accounts.google.com", "aud": "test-client-id", "sub": f"sub_{uid}", "email": email, "email_verified": True},
    ):
        g_res = client.post("/api/v1/auth/oauth/google/verify", json={"credential": "mock.jwt"})
        assert g_res.status_code == 200
        assert g_res.json()["two_factor_required"] is True
        assert "access_token" not in g_res.json()

    # 7. Disable 2FA cleanly
    dis = client.post("/api/v1/auth/2fa/disable", headers={"Authorization": f"Bearer {new_tok}"}, json={"code": totp_at(secret)})
    assert dis.status_code == 200
    assert dis.json()["enabled"] is False


def test_google_configure_requires_admin_key(monkeypatch):
    monkeypatch.setattr(settings, "ADMIN_API_KEY", "")
    res = client.post("/api/v1/auth/oauth/google/configure", json={"client_id": "x", "client_secret": "y"})
    assert res.status_code == 403
