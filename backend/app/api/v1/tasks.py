import asyncio
import json
from fastapi import APIRouter, HTTPException
from fastapi.responses import StreamingResponse

from app.services.task_service import cancel_task, get_task

router = APIRouter(prefix="/tasks", tags=["tasks"])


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
