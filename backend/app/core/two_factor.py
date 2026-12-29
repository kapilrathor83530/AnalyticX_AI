"""Pure-Python RFC 6238 TOTP (Google Authenticator compatible) and 2FA challenge tokens."""

import base64
from datetime import datetime, timedelta, timezone
import hashlib
import hmac
import secrets
import struct
import time
from typing import Any, Dict, Optional
from urllib.parse import quote

from jose import JWTError, jwt
from reportlab.graphics import renderSVG
from reportlab.graphics.barcode import qr
from reportlab.graphics.shapes import Drawing

from app.core.config import settings


def generate_totp_secret(num_bytes: int = 20) -> str:
    """Generates a 160-bit Base32 TOTP secret compatible with authenticator apps."""
    return base64.b32encode(secrets.token_bytes(num_bytes)).decode("ascii").rstrip("=")


def _normalize_b32(secret: str) -> bytes:
    cleaned = "".join(secret.strip().split()).upper()
    pad_len = (-len(cleaned)) % 8
    return base64.b32decode(cleaned + ("=" * pad_len), casefold=True)


def totp_at(secret: str, for_time: Optional[int] = None, period: int = 30, digits: int = 6) -> str:
    """Computes an RFC 6238 HMAC-SHA1 TOTP code for the given Unix timestamp."""
    timestamp = int(for_time if for_time is not None else time.time())
    counter = timestamp // period
    key = _normalize_b32(secret)
    msg = struct.pack(">Q", counter)
    digest = hmac.new(key, msg, hashlib.sha1).digest()
    offset = digest[-1] & 0x0F
    code_int = struct.unpack(">I", digest[offset:offset + 4])[0] & 0x7FFFFFFF
    return str(code_int % (10 ** digits)).zfill(digits)


def verify_totp_code(secret: str, code: str, window: int = 1, period: int = 30) -> bool:
    """Validates a 6-digit TOTP code within +/- `window` 30s steps using constant-time comparison."""
    if not secret or not code:
        return False
    cleaned = "".join(ch for ch in code.strip() if ch.isdigit())
    if len(cleaned) != 6:
        return False
    now = int(time.time())
    matched = False
    for offset in range(-window, window + 1):
        expected = totp_at(secret, for_time=now + offset * period, period=period)
        if hmac.compare_digest(cleaned, expected):
            matched = True
    return matched


def build_otpauth_uri(email: str, secret: str, issuer: str = "Analyticx AI") -> str:
    label = f"{quote(issuer)}:{quote(email)}"
    return (
        f"otpauth://totp/{label}"
        f"?secret={quote(secret)}&issuer={quote(issuer)}&algorithm=SHA1&digits=6&period=30"
    )


def generate_qr_svg_data_uri(uri: str, size: int = 180) -> str:
    """Renders an inline SVG data URI locally without leaking secrets to external QR services."""
    widget = qr.QrCodeWidget(uri)
    bounds = widget.getBounds()
    width = max(1.0, bounds[2] - bounds[0])
    height = max(1.0, bounds[3] - bounds[1])
    drawing = Drawing(size, size, transform=[size / width, 0, 0, size / height, 0, 0])
    drawing.add(widget)
    svg_str = renderSVG.drawToString(drawing)
    encoded = base64.b64encode(svg_str.encode("utf-8")).decode("ascii")
    return f"data:image/svg+xml;base64,{encoded}"


def create_2fa_challenge_token(user_id: int, method: str = "totp", remember_me: bool = False) -> str:
    """Signs a 5-minute pending-2FA token; never accepted by get_current_user."""
    expire = datetime.now(timezone.utc) + timedelta(minutes=5)
    payload: Dict[str, Any] = {
        "sub": str(user_id),
        "type": "2fa_pending",
        "method": method,
        "remember_me": bool(remember_me),
        "exp": expire,
    }
    return jwt.encode(payload, settings.JWT_SECRET, algorithm=settings.JWT_ALGORITHM)


def decode_2fa_challenge_token(token: str) -> Optional[Dict[str, Any]]:
    try:
        payload = jwt.decode(token, settings.JWT_SECRET, algorithms=[settings.JWT_ALGORITHM])
        if payload.get("type") != "2fa_pending":
            return None
        return payload
    except JWTError:
        return None
