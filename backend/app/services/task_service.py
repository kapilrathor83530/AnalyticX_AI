"""Thread-safe Background Task Manager with Progress Tracking, Deduplication & Cancellation."""
from __future__ import annotations

from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
import threading
import time
import uuid
from typing import Any, Callable, Dict, Optional


_TASKS: Dict[str, Dict[str, Any]] = {}
_ACTIVE_DEDUPE_KEYS: Dict[str, str] = {}
_LOCK = threading.RLock()
_EXECUTOR = ThreadPoolExecutor(max_workers=3, thread_name_prefix="analyticx_bg")
_MAX_TASK_HISTORY = 200


def _prune_old_tasks() -> None:
    if len(_TASKS) <= _MAX_TASK_HISTORY:
        return
    finished = [
        (tid, t.get("updated_at_ts", 0.0))
        for tid, t in _TASKS.items()
        if t.get("status") in {"done", "error", "cancelled"}
    ]
    finished.sort(key=lambda x: x[1])
    for tid, _ in finished[: max(0, len(_TASKS) - _MAX_TASK_HISTORY)]:
        _TASKS.pop(tid, None)


def update_task_progress(task_id: str, progress: int, stage: str) -> None:
    with _LOCK:
        task = _TASKS.get(task_id)
        if not task or task.get("status") in {"cancelled", "error"}:
            return
        task["progress"] = max(0, min(100, int(progress)))
        task["stage"] = stage
        task["updated_at"] = datetime.now(timezone.utc).isoformat()
        task["updated_at_ts"] = time.time()


def is_task_cancelled(task_id: str) -> bool:
    with _LOCK:
        task = _TASKS.get(task_id)
        return bool(task and task.get("cancel_requested"))


def start_or_reuse_task(
    dedupe_key: Optional[str],
    func: Callable,
    *args,
    initial_stage: str = "Queued for analysis",
    **kwargs,
) -> str:
    """Starts a bounded background task or returns the existing active task_id for duplicate requests."""
    with _LOCK:
        if dedupe_key and dedupe_key in _ACTIVE_DEDUPE_KEYS:
            existing_id = _ACTIVE_DEDUPE_KEYS[dedupe_key]
            existing = _TASKS.get(existing_id)
            if existing and existing.get("status") in {"pending", "running"}:
                return existing_id
            _ACTIVE_DEDUPE_KEYS.pop(dedupe_key, None)

        task_id = uuid.uuid4().hex
        now_iso = datetime.now(timezone.utc).isoformat()
        now_ts = time.time()
        _TASKS[task_id] = {
            "task_id": task_id,
            "dedupe_key": dedupe_key,
            "status": "pending",
            "progress": 5,
            "stage": initial_stage,
            "result": None,
            "error": None,
            "cancel_requested": False,
            "started_at": now_iso,
            "updated_at": now_iso,
            "updated_at_ts": now_ts,
            "elapsed_ms": 0.0,
        }
        if dedupe_key:
            _ACTIVE_DEDUPE_KEYS[dedupe_key] = task_id
        _prune_old_tasks()

    def runner():
        t0 = time.perf_counter()
        with _LOCK:
            if _TASKS[task_id].get("cancel_requested"):
                _TASKS[task_id]["status"] = "cancelled"
                _TASKS[task_id]["stage"] = "Cancelled before start"
                if dedupe_key and _ACTIVE_DEDUPE_KEYS.get(dedupe_key) == task_id:
                    _ACTIVE_DEDUPE_KEYS.pop(dedupe_key, None)
                return
            _TASKS[task_id]["status"] = "running"
            _TASKS[task_id]["progress"] = 15
            _TASKS[task_id]["stage"] = "Running analytics"
            _TASKS[task_id]["updated_at"] = datetime.now(timezone.utc).isoformat()

        try:
            # Pass task_id if target function accepts progress callbacks cleanly
            try:
                result = func(*args, _task_id=task_id, **kwargs)
            except TypeError:
                result = func(*args, **kwargs)
            with _LOCK:
                if _TASKS[task_id].get("cancel_requested"):
                    _TASKS[task_id]["status"] = "cancelled"
                    _TASKS[task_id]["stage"] = "Cancelled"
                else:
                    _TASKS[task_id]["status"] = "done"
                    _TASKS[task_id]["progress"] = 100
                    _TASKS[task_id]["stage"] = "Completed"
                    _TASKS[task_id]["result"] = result
                _TASKS[task_id]["elapsed_ms"] = round((time.perf_counter() - t0) * 1000, 2)
                _TASKS[task_id]["updated_at"] = datetime.now(timezone.utc).isoformat()
                _TASKS[task_id]["updated_at_ts"] = time.time()
        except Exception as exc:
            with _LOCK:
                _TASKS[task_id]["status"] = "error"
                _TASKS[task_id]["stage"] = "Failed"
                _TASKS[task_id]["error"] = str(exc)
                _TASKS[task_id]["elapsed_ms"] = round((time.perf_counter() - t0) * 1000, 2)
                _TASKS[task_id]["updated_at"] = datetime.now(timezone.utc).isoformat()
                _TASKS[task_id]["updated_at_ts"] = time.time()
        finally:
            with _LOCK:
                if dedupe_key and _ACTIVE_DEDUPE_KEYS.get(dedupe_key) == task_id:
                    _ACTIVE_DEDUPE_KEYS.pop(dedupe_key, None)

    _EXECUTOR.submit(runner)
    return task_id


def start_task(func: Callable, *args, **kwargs) -> str:
    return start_or_reuse_task(None, func, *args, **kwargs)


def cancel_task(task_id: str) -> Dict[str, Any]:
    with _LOCK:
        task = _TASKS.get(task_id)
        if not task:
            return {"status": "missing"}
        if task["status"] in {"done", "error", "cancelled"}:
            return dict(task)
        task["cancel_requested"] = True
        if task["status"] == "pending":
            task["status"] = "cancelled"
            task["stage"] = "Cancelled"
            dk = task.get("dedupe_key")
            if dk and _ACTIVE_DEDUPE_KEYS.get(dk) == task_id:
                _ACTIVE_DEDUPE_KEYS.pop(dk, None)
        return dict(task)


def get_task(task_id: str) -> Dict[str, Any]:
    with _LOCK:
        task = _TASKS.get(task_id)
        if not task:
            return {"status": "missing"}
        return {k: v for k, v in task.items() if k != "updated_at_ts"}
