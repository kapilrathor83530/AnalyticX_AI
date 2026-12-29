from datetime import datetime
from sqlalchemy import BigInteger, Boolean, Column, DateTime, Float, ForeignKey, Integer, JSON, String, Text
from sqlalchemy.orm import backref, relationship

from app.database import Base


class ProjectAnalysisRun(Base):
    """Stores the execution trace and executive EDA summary for an active dataset version."""
    __tablename__ = "project_analysis_runs"

    id = Column(Integer, primary_key=True, index=True)
    dataset_id = Column(Integer, ForeignKey("datasets.id", ondelete="CASCADE"), nullable=False, index=True)
    dataset_fingerprint = Column(String(64), nullable=False, index=True)
    executive_summary = Column(JSON, nullable=False)
    eda_summary = Column(JSON, nullable=False)
    quality_score = Column(Float, nullable=False, default=100.0)
    status = Column(String(32), nullable=False, default="completed")
    created_at = Column(DateTime, default=datetime.utcnow, nullable=False)

    dataset = relationship("Dataset", backref=backref("analysis_runs", cascade="all, delete-orphan", passive_deletes=True))
    insights = relationship("ProjectInsight", backref="analysis_run", cascade="all, delete-orphan")


class ProjectInsight(Base):
    """Stores individual evidence-grounded insights with full auditability and status tracking."""
    __tablename__ = "project_insights"

    id = Column(Integer, primary_key=True, index=True)
    dataset_id = Column(Integer, ForeignKey("datasets.id", ondelete="CASCADE"), nullable=False, index=True)
    analysis_run_id = Column(Integer, ForeignKey("project_analysis_runs.id", ondelete="CASCADE"), nullable=True, index=True)
    dataset_fingerprint = Column(String(64), nullable=False, index=True)

    category = Column(String(64), nullable=False, default="performance")  # performance, anomaly, quality, trend, risk, opportunity
    priority = Column(String(32), nullable=False, default="medium")        # high, medium, low
    title = Column(String(255), nullable=False)
    explanation = Column(Text, nullable=False)
    supporting_metrics = Column(JSON, nullable=True)                      # metric_name, value, comparison, calculation_formula
    evidence_data = Column(JSON, nullable=True)                           # table rows, chart specs, series
    methodology = Column(Text, nullable=True)                             # e.g., "IQR 1.5 fence", "Pearson r"
    confidence_score = Column(Float, nullable=False, default=0.90)        # 0.0 to 1.0
    confidence_justification = Column(Text, nullable=True)
    recommended_action = Column(Text, nullable=True)
    action_type = Column(String(64), nullable=True)                       # create_chart, deeper_analysis, explore_dashboard, remediate_data
    action_payload = Column(JSON, nullable=True)
    source_columns = Column(JSON, nullable=True)                          # list of column names involved
    status = Column(String(32), nullable=False, default="new")             # new, saved, dismissed, resolved
    is_stale = Column(Boolean, nullable=False, default=False)
    created_at = Column(DateTime, default=datetime.utcnow, nullable=False)
    updated_at = Column(DateTime, default=datetime.utcnow, onupdate=datetime.utcnow, nullable=False)

    dataset = relationship("Dataset", backref=backref("project_insights", cascade="all, delete-orphan", passive_deletes=True))
