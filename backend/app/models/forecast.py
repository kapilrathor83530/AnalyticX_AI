from datetime import datetime

from sqlalchemy import Column, DateTime, Float, ForeignKey, Integer, JSON, String, Text
from sqlalchemy.orm import relationship

from app.database import Base


class ForecastRun(Base):
    __tablename__ = "forecast_runs"

    id = Column(Integer, primary_key=True, index=True)
    dataset_id = Column(Integer, ForeignKey("datasets.id", ondelete="CASCADE"), nullable=False, index=True)
    model_type = Column(String(64), nullable=False)
    target_column = Column(String(255), nullable=False)
    date_column = Column(String(255), nullable=False)
    group_dimension = Column(String(255), nullable=True)
    group_value = Column(String(255), nullable=True)
    horizon = Column(Integer, nullable=False, default=12)
    frequency = Column(String(16), nullable=False, default="M")
    metrics = Column(JSON, default=dict)
    predictions = Column(JSON, default=list)
    candidate_models = Column(JSON, default=list)
    backtest_results = Column(JSON, default=dict)
    confidence_intervals = Column(JSON, default=dict)
    scenarios = Column(JSON, default=dict)
    insights = Column(JSON, default=dict)
    data_validation = Column(JSON, default=dict)
    training_time_ms = Column(Float, nullable=True, default=0.0)
    notes = Column(Text, nullable=True)
    created_at = Column(DateTime, default=datetime.utcnow, nullable=False)
