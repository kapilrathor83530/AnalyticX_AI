from datetime import datetime

from sqlalchemy import Boolean, Column, DateTime, ForeignKey, Integer, String, Text

from app.database import Base


class Notification(Base):
    __tablename__ = "notifications"

    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id", ondelete="CASCADE"), nullable=True, index=True)
    title = Column(String(255), nullable=False)
    message = Column(Text, nullable=False)
    level = Column(String(32), default="info")
    is_read = Column(Boolean, default=False, nullable=False)
    link = Column(String(255), nullable=True)
    event_type = Column(String(64), default="general", nullable=False)
    created_at = Column(DateTime, default=datetime.utcnow, nullable=False)
