from datetime import datetime

from sqlalchemy import Column, DateTime, ForeignKey, Integer, JSON, String, Text

from app.database import Base


class Transformation(Base):
    __tablename__ = "transformations"

    id = Column(Integer, primary_key=True, index=True)
    dataset_id = Column(Integer, ForeignKey("datasets.id", ondelete="CASCADE"), nullable=False, index=True)
    transformation_type = Column(String(64), nullable=False)
    parameters = Column(JSON, default=dict)
    description = Column(Text, nullable=True)
    columns_affected = Column(JSON, default=list)
    status = Column(String(32), default="applied", nullable=False)
    trigger_source = Column(String(32), default="user", nullable=False)
    row_count_before = Column(Integer, default=0)
    row_count_after = Column(Integer, default=0)
    applied_at = Column(DateTime, default=datetime.utcnow, nullable=False)
