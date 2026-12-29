import asyncio
import json
from typing import Any, Dict, Optional

import numpy as np
import pandas as pd
from fastapi import APIRouter, Depends, HTTPException
from fastapi.responses import StreamingResponse
from pydantic import BaseModel
from sqlalchemy.orm import Session

from app.database import SessionLocal, get_db
from app.models.dataset import Dataset
from app.services.data_service import get_cached_eda, get_dataset_understanding
from app.services.project_insights_service import get_or_run_project_insights
from app.services.task_service import cancel_task, get_task, start_or_reuse_task, update_task_progress

router = APIRouter(prefix="/tasks", tags=["tasks"])
jobs_router = APIRouter(prefix="/jobs", tags=["jobs"])

_STATE_MAP = {
    "pending": "QUEUED",
    "running": "ANALYZING",
    "done": "COMPLETED",
    "error": "FAILED",
    "cancelled": "CANCELLED",
}


class CompatJobSubmit(BaseModel):
    datasetId: int
    jobType: str = "EDA"
    priority: Optional[int] = 5
    idempotencyKey: Optional[str] = None
    options: Optional[Dict[str, Any]] = None


def _to_job_status(task: Dict[str, Any], dataset_id: int = 0, job_type: str = "EDA") -> Dict[str, Any]:
    raw_status = str(task.get("status", "pending"))
    return {
        "jobId": task.get("task_id"),
        "datasetId": dataset_id,
        "jobType": job_type,
        "state": _STATE_MAP.get(raw_status, "ANALYZING"),
        "progress": int(task.get("progress", 0)),
        "currentStage": str(task.get("stage", "Processing...")),
        "errorMessage": task.get("error"),
        "updatedAt": task.get("updated_at"),
    }


@router.get("/{task_id}")
def task_status(task_id: str):
    task = get_task(task_id)
    if task.get("status") == "missing":
        raise HTTPException(status_code=404, detail="Task not found")
    return task


@router.post("/{task_id}/cancel")
def cancel_background_task(task_id: str):
    res = cancel_task(task_id)
    if res.get("status") == "missing":
        raise HTTPException(status_code=404, detail="Task not found")
    return res


@router.get("/{task_id}/events")
async def stream_task_events(task_id: str):
    initial = get_task(task_id)
    if initial.get("status") == "missing":
        raise HTTPException(status_code=404, detail="Task not found")

    async def event_gen():
        last_signature = None
        while True:
            current = get_task(task_id)
            sig = (current.get("status"), current.get("progress"), current.get("stage"))
            if sig != last_signature:
                last_signature = sig
                yield f"data: {json.dumps(current, default=str)}\n\n"
            if current.get("status") in {"done", "error", "cancelled", "missing"}:
                break
            await asyncio.sleep(0.35)

    return StreamingResponse(
        event_gen(),
        media_type="text/event-stream",
        headers={"Cache-Control": "no-cache", "Connection": "keep-alive"},
    )


@jobs_router.post("", status_code=202)
def submit_compat_job(payload: CompatJobSubmit, db: Session = Depends(get_db)):
    ds = db.query(Dataset).filter(Dataset.id == payload.datasetId).first()
    if not ds:
        raise HTTPException(status_code=404, detail=f"Dataset #{payload.datasetId} not found")

    job_type = (payload.jobType or "EDA").upper()
    dedupe_key = payload.idempotencyKey or f"pyjob:{payload.datasetId}:{job_type}"
    refresh = bool((payload.options or {}).get("refresh", False))

    def _json_default(obj: Any) -> Any:
        if isinstance(obj, np.integer):
            return int(obj)
        if isinstance(obj, np.floating):
            return float(obj)
        if isinstance(obj, np.bool_):
            return bool(obj)
        if isinstance(obj, np.ndarray):
            return obj.tolist()
        if isinstance(obj, pd.Timestamp):
            return obj.isoformat()
        if isinstance(obj, pd.DataFrame):
            return obj.head(50).to_dict(orient="records")
        return str(obj)

    def _run_py_job(ds_id: int, jtype: str, force_ref: bool, _task_id: Optional[str] = None):
        job_db = SessionLocal()
        try:
            dataset = job_db.query(Dataset).filter(Dataset.id == ds_id).first()
            if not dataset:
                raise ValueError(f"Dataset #{ds_id} not found")
            if _task_id:
                update_task_progress(_task_id, 25, "Profiling columns and types")
            understanding = get_dataset_understanding(dataset)
            if _task_id:
                update_task_progress(_task_id, 60, "Computing statistical EDA")
            eda = get_cached_eda(dataset)
            out: Dict[str, Any] = {
                "dataset_id": ds_id,
                "job_type": jtype,
                "understanding": {
                    "validation": understanding.get("validation"),
                    "profile": understanding.get("profile"),
                },
                "eda": eda,
            }
            if jtype in {"PROJECT_INSIGHTS", "FULL_PIPELINE"}:
                if _task_id:
                    update_task_progress(_task_id, 85, "Synthesizing project insights")
                insights = get_or_run_project_insights(dataset_id=ds_id, force_refresh=force_ref, db=job_db)
                if isinstance(insights, dict):
                    out.update(insights)
            return json.loads(json.dumps(out, default=_json_default))
        finally:
            job_db.close()

    task_id = start_or_reuse_task(
        dedupe_key,
        _run_py_job,
        payload.datasetId,
        job_type,
        refresh,
        initial_stage="Queued for background execution",
    )
    task = get_task(task_id)
    return _to_job_status(task, dataset_id=payload.datasetId, job_type=job_type)


@jobs_router.get("/{job_id}")
def get_compat_job_status(job_id: str):
    task = get_task(job_id)
    if task.get("status") == "missing":
        raise HTTPException(status_code=404, detail="Job not found")
    return _to_job_status(task)


@jobs_router.post("/{job_id}/cancel")
def cancel_compat_job(job_id: str):
    res = cancel_task(job_id)
    if res.get("status") == "missing":
        raise HTTPException(status_code=404, detail="Job not found")
    return _to_job_status(res)


@jobs_router.get("/{job_id}/result")
def get_compat_job_result(job_id: str):
    task = get_task(job_id)
    if task.get("status") == "missing":
        raise HTTPException(status_code=404, detail="Job not found")
    if task.get("status") != "done":
        raise HTTPException(status_code=409, detail=f"Job not completed ({task.get('status')})")
    return {
        "jobId": job_id,
        "datasetId": (task.get("result") or {}).get("dataset_id", 0),
        "resultType": (task.get("result") or {}).get("job_type", "EDA"),
        "validated": True,
        "result": task.get("result"),
    }


@jobs_router.get("/{job_id}/events")
async def stream_compat_job_events(job_id: str):
    initial = get_task(job_id)
    if initial.get("status") == "missing":
        raise HTTPException(status_code=404, detail="Job not found")

    async def event_gen():
        last_signature = None
        while True:
            current = get_task(job_id)
            sig = (current.get("status"), current.get("progress"), current.get("stage"))
            if sig != last_signature:
                last_signature = sig
                payload = _to_job_status(current)
                yield f"event: job_update\ndata: {json.dumps(payload, default=str)}\n\n"
            if current.get("status") in {"done", "error", "cancelled", "missing"}:
                break
            await asyncio.sleep(0.35)

    return StreamingResponse(
        event_gen(),
        media_type="text/event-stream",
        headers={"Cache-Control": "no-cache", "Connection": "keep-alive"},
    )
