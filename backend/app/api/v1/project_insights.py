"""API Endpoints for Advanced Project Insights Mode in Analyticx AI."""
import logging
from typing import Any, Dict, Optional
from fastapi import APIRouter, Body, Depends, HTTPException, Query
from sqlalchemy.orm import Session

from app.database import get_db
from app.services.project_insights_service import (
    answer_project_chat,
    execute_insight_action,
    get_or_run_project_insights,
    update_insight_status,
)
from app.services.task_service import get_task, start_or_reuse_task, update_task_progress

logger = logging.getLogger(__name__)

router = APIRouter(prefix="/project-insights", tags=["project-insights"])


@router.get("/{dataset_id}")
def get_insights(
    dataset_id: int,
    refresh: bool = Query(False, description="Force re-analysis"),
    db: Session = Depends(get_db),
):
    """Retrieves cached or computed project insights, automated EDA, and executive summary."""
    try:
        data = get_or_run_project_insights(dataset_id=dataset_id, force_refresh=refresh, db=db)
        return data
    except ValueError as e:
        raise HTTPException(status_code=404, detail=str(e))
    except Exception as e:
        logger.error(f"Error generating project insights for dataset {dataset_id}: {e}", exc_info=True)
        raise HTTPException(status_code=500, detail=f"Failed to generate project insights: {str(e)}")


@router.post("/{dataset_id}/refresh")
def refresh_insights(dataset_id: int, db: Session = Depends(get_db)):
    """Forces fresh automated analysis and re-generates all insights."""
    try:
        data = get_or_run_project_insights(dataset_id=dataset_id, force_refresh=True, db=db)
        return data
    except ValueError as e:
        raise HTTPException(status_code=404, detail=str(e))
    except Exception as e:
        logger.error(f"Error refreshing project insights for dataset {dataset_id}: {e}", exc_info=True)
        raise HTTPException(status_code=500, detail=f"Failed to refresh project insights: {str(e)}")


@router.post("/{dataset_id}/jobs")
def start_project_insights_job(
    dataset_id: int,
    refresh: bool = Query(False),
    db: Session = Depends(get_db),
):
    """Starts or reuses an asynchronous background Project Insights analysis task."""
    from app.models.dataset import Dataset

    ds = db.query(Dataset).filter(Dataset.id == dataset_id).first()
    if not ds:
        raise HTTPException(status_code=404, detail=f"Dataset #{dataset_id} not found")

    dedupe_key = f"insights:{dataset_id}:refresh={refresh}"

    def _run_job(ds_id: int, force_ref: bool, _task_id: str | None = None):
        from app.database import SessionLocal

        job_db = SessionLocal()
        try:
            if _task_id:
                update_task_progress(_task_id, 25, "Loading & profiling dataset")
            res = get_or_run_project_insights(dataset_id=ds_id, force_refresh=force_ref, db=job_db)
            if _task_id:
                update_task_progress(_task_id, 95, "Persisting validated insights")
            return res
        finally:
            job_db.close()

    task_id = start_or_reuse_task(dedupe_key, _run_job, dataset_id, refresh, initial_stage="Queued for insight generation")
    return {"task_id": task_id, "dataset_id": dataset_id, "status": "queued"}


@router.get("/{dataset_id}/jobs/{task_id}")
def get_project_insights_job_status(dataset_id: int, task_id: str):
    """Polls progress and final validated result of a background Project Insights job."""
    task = get_task(task_id)
    if task.get("status") == "missing":
        raise HTTPException(status_code=404, detail="Task not found")
    return task


@router.patch("/{dataset_id}/insights/{insight_id}")
def set_insight_status(
    dataset_id: int,
    insight_id: int,
    payload: Dict[str, Any] = Body(...),
    db: Session = Depends(get_db),
):
    """Updates insight state: 'saved', 'dismissed', 'new', 'resolved'."""
    status = payload.get("status")
    if not status:
        raise HTTPException(status_code=400, detail="Missing required field 'status'")
    try:
        res = update_insight_status(insight_id=insight_id, status=status, db=db)
        return res
    except ValueError as e:
        raise HTTPException(status_code=400, detail=str(e))
    except Exception as e:
        raise HTTPException(status_code=500, detail=str(e))


@router.post("/{dataset_id}/action")
def run_action(
    dataset_id: int,
    payload: Dict[str, Any] = Body(...),
    db: Session = Depends(get_db),
):
    """
    Executes a concrete action derived from an insight:
    - create_chart: Adds widget directly to dataset's dashboard
    - deeper_analysis: Runs ANOVA F-test or Z-Score anomaly scan
    - save / dismiss: Updates status
    """
    action_type = payload.get("action_type")
    insight_id = payload.get("insight_id")
    action_payload = payload.get("payload") or {}

    if not action_type:
        raise HTTPException(status_code=400, detail="Missing required field 'action_type'")

    try:
        result = execute_insight_action(
            dataset_id=dataset_id,
            action_type=action_type,
            payload=action_payload,
            insight_id=insight_id,
            db=db,
        )
        return result
    except ValueError as e:
        raise HTTPException(status_code=400, detail=str(e))
    except Exception as e:
        logger.error(f"Action execution error on dataset {dataset_id}: {e}", exc_info=True)
        raise HTTPException(status_code=500, detail=str(e))


@router.post("/{dataset_id}/chat")
def project_chat(
    dataset_id: int,
    payload: Dict[str, Any] = Body(...),
    db: Session = Depends(get_db),
):
    """Context-aware AI Q&A grounded in active project computations and findings."""
    question = payload.get("question", "").strip()
    if not question:
        raise HTTPException(status_code=400, detail="Question cannot be empty")

    try:
        res = answer_project_chat(dataset_id=dataset_id, question=question, db=db)
        return res
    except ValueError as e:
        raise HTTPException(status_code=404, detail=str(e))
    except Exception as e:
        logger.error(f"Project chat error on dataset {dataset_id}: {e}", exc_info=True)
        raise HTTPException(status_code=500, detail=str(e))
