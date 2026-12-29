from datetime import datetime

from sqlalchemy import Boolean, Column, DateTime, Integer, JSON, String

from app.database import Base


class User(Base):
    __tablename__ = "users"

    id = Column(Integer, primary_key=True, index=True)
    email = Column(String(255), unique=True, nullable=False, index=True)
    hashed_password = Column(String(255), nullable=False)
    full_name = Column(String(255), nullable=True)
    is_active = Column(Boolean, default=True, nullable=False)
    is_verified = Column(Boolean, default=False, nullable=False)
    email_verified = Column(Boolean, default=False, nullable=False)
    auth_provider = Column(String(64), default="password", nullable=False)  # 'email_otp', 'google', 'password'
    account_status = Column(String(32), default="active", nullable=False)   # 'active', 'suspended', 'pending'

    # Verification and Password Reset
    email_verification_token = Column(String(255), nullable=True)
    email_verification_expires_at = Column(DateTime, nullable=True)
    password_reset_token = Column(String(255), nullable=True)
    password_reset_expires_at = Column(DateTime, nullable=True)

    # Personalized Profile & Onboarding
    role = Column(String(128), default="Data Analyst", nullable=False)
    primary_goal = Column(JSON, default=list)
    experience_level = Column(String(64), default="Intermediate", nullable=False)
    preferences = Column(JSON, default=dict)
    onboarding_completed = Column(Boolean, default=False, nullable=False)
    avatar_url = Column(String(255), nullable=True)
    profile_image_url = Column(String(255), nullable=True)
    google_sub = Column(String(255), unique=True, nullable=True, index=True)
    last_login_at = Column(DateTime, nullable=True)
    last_login_method = Column(String(64), nullable=True)
    last_login_ip = Column(String(64), nullable=True)
    timezone = Column(String(64), default="UTC", nullable=False)
    preferred_language = Column(String(32), default="en", nullable=False)

    # 2-Step Verification (TOTP Authenticator)
    two_factor_enabled = Column(Boolean, default=False, nullable=False)
    two_factor_secret = Column(String(64), nullable=True)
    two_factor_method = Column(String(32), default="totp", nullable=False)

    created_at = Column(DateTime, default=datetime.utcnow, nullable=False)
    updated_at = Column(DateTime, default=datetime.utcnow, onupdate=datetime.utcnow)


class EmailOtpChallenge(Base):
    __tablename__ = "email_otp_challenges"

    id = Column(Integer, primary_key=True, index=True)
    email = Column(String(255), nullable=False, index=True)
    challenge_id = Column(String(64), unique=True, nullable=False, index=True)
    hashed_code = Column(String(255), nullable=False)
    purpose = Column(String(32), nullable=False, default="login")  # 'login', 'signup', 'link', 'reset'
    attempts = Column(Integer, default=0, nullable=False)
    max_attempts = Column(Integer, default=5, nullable=False)
    status = Column(String(32), default="pending", nullable=False)  # 'pending', 'consumed', 'expired', 'exhausted'
    expires_at = Column(DateTime, nullable=False)
    cooldown_until = Column(DateTime, nullable=False)
    consumed_at = Column(DateTime, nullable=True)
    ip_address = Column(String(64), nullable=True)
    created_at = Column(DateTime, default=datetime.utcnow, nullable=False)
