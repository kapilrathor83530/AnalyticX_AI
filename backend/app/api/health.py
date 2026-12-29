import os
import shutil
import time
from fastapi import APIRouter
from sqlalchemy import text
from app.database import engine

router = APIRouter(tags=["health"])


@router.get("/health")
def health_check():
    db_status = "connected"
    latency_ms = 0.0
    try:
        t0 = time.perf_counter()
        with engine.connect() as conn:
            conn.execute(text("SELECT 1"))
        latency_ms = round((time.perf_counter() - t0) * 1000, 2)
    except Exception as e:
        db_status = f"unhealthy: {str(e)}"

    disk_info = {}
    try:
        total, used, free = shutil.disk_usage(os.getcwd())
        disk_info = {
            "total_gb": round(total / (1024**3), 2),
            "free_gb": round(free / (1024**3), 2),
            "used_gb": round(used / (1024**3), 2),
            "status": "healthy" if free > 500 * 1024 * 1024 else "warning_low_disk",
        }
    except Exception:
        disk_info = {"status": "unavailable"}

    return {
        "status": "healthy" if db_status == "connected" else "degraded",
        "app": "Analyticx AI",
        "version": "1.0.0",
        "database": {
            "status": db_status,
            "dialect": engine.dialect.name,
            "latency_ms": latency_ms,
        },
        "storage": disk_info,
    }


@router.get("/internal/health")
async def internal_readiness():
    """Combined readiness probe checking Python DB + local Ollama availability."""
    base = health_check()
    ollama_ok = False
    ollama_model = None
    try:
        from app.llm.model_manager import model_manager

        ollama_status = await model_manager.status()
        ollama_ok = bool(ollama_status.get("available") or ollama_status.get("ollama_running"))
        ollama_model = ollama_status.get("active_model") or ollama_status.get("default_model")
    except Exception:
        ollama_ok = False

    base["ollama"] = {
        "available": ollama_ok,
        "model": ollama_model,
    }
    return base
