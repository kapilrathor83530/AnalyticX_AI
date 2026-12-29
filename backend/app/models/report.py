from datetime import datetime
from sqlalchemy import BigInteger, Boolean, Column, DateTime, ForeignKey, Integer, JSON, String, Text
from sqlalchemy.orm import relationship

from app.database import Base


class ReportRecord(Base):
    __tablename__ = "reports"

    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id", ondelete="SET NULL"), nullable=True, index=True)
    workspace_id = Column(Integer, ForeignKey("workspaces.id", ondelete="SET NULL"), nullable=True, index=True)
    dataset_id = Column(Integer, ForeignKey("datasets.id", ondelete="CASCADE"), nullable=True, index=True)
    dashboard_id = Column(Integer, ForeignKey("dashboards.id", ondelete="SET NULL"), nullable=True, index=True)

    title = Column(String(255), nullable=False)
    report_type = Column(String(64), nullable=False, index=True)  # statistical, insights, forecast, dashboard, cleaning, simulation, package
    export_format = Column(String(32), nullable=False, index=True)  # pdf, xlsx, csv, zip, json, docx, pptx
    file_path = Column(String(500), nullable=True)
    file_size_bytes = Column(BigInteger, nullable=True, default=0)
    status = Column(String(32), default="ready", nullable=False)  # ready, generating, failed
    dataset_version = Column(Integer, default=1, nullable=False)
    is_stale = Column(Boolean, default=False, nullable=False)

    parameters = Column(JSON, default=dict)
    report_metadata = Column(JSON, default=dict)

    created_at = Column(DateTime, default=datetime.utcnow, nullable=False)
    updated_at = Column(DateTime, default=datetime.utcnow, onupdate=datetime.utcnow, nullable=False)

    dataset = relationship("Dataset", backref="reports")
    user = relationship("User", backref="reports")
