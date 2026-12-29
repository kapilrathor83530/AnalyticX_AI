from datetime import datetime

from sqlalchemy import BigInteger, Boolean, Column, DateTime, Float, ForeignKey, Integer, JSON, LargeBinary, String, Text
from sqlalchemy.dialects import mysql
from sqlalchemy.orm import relationship

from app.database import Base


class Dataset(Base):
    __tablename__ = "datasets"

    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id", ondelete="SET NULL"), nullable=True, index=True)
    workspace_id = Column(Integer, ForeignKey("workspaces.id", ondelete="SET NULL"), nullable=True, index=True)
    is_sample = Column(Boolean, default=False, nullable=False)

    name = Column(String(255), nullable=False)
    original_filename = Column(String(255), nullable=False)
    stored_path = Column(Text, nullable=False)
    size_bytes = Column(BigInteger, nullable=False)
    row_count = Column(Integer, nullable=False, default=0)
    column_count = Column(Integer, nullable=False, default=0)
    status = Column(String(64), nullable=False, default="Analysis Ready")
    parent_id = Column(Integer, ForeignKey("datasets.id", ondelete="SET NULL"), nullable=True)
    version = Column(Integer, nullable=False, default=1)
    quality_score = Column(Float, nullable=True)
    dataset_metadata = Column(JSON, nullable=True)
    file_content_zlib = Column(LargeBinary().with_variant(mysql.LONGBLOB(), "mysql"), nullable=True)
    created_at = Column(DateTime, default=datetime.utcnow, nullable=False)

    dashboards = relationship("Dashboard", backref="dataset")
