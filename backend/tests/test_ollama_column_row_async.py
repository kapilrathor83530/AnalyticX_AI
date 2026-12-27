"""Tests for Column Resolver, Ambiguity Clarification, Row-Level Retrieval, Ollama CPU Config & Background Task Progress."""
from __future__ import annotations

import asyncio
import time
import pandas as pd
from fastapi.testclient import TestClient

from app.agents.orchestrator import execute_agent_task, run_workflow
from app.analytics.column_resolver import (
    build_compact_schema_context,
    execute_row_query,
    format_schema_for_prompt,
    resolve_columns_in_query,
)
from app.core.config import settings
from app.llm.ollama_client import _build_ollama_options
from app.main import app
from app.schemas.agent import AgentTaskRequest
from app.services.task_service import cancel_task, get_task, start_or_reuse_task, update_task_progress

client = TestClient(app)


def test_ollama_cpu_optimization_options() -> None:
    opts = _build_ollama_options(temperature=0.1, max_tokens=256, num_ctx=2048)
    assert opts["num_gpu"] == settings.LLM_NUM_GPU == 0
    assert opts["num_ctx"] == 2048
    assert opts["num_predict"] == 256
    assert 2 <= opts["num_thread"] <= 6


def test_column_resolution_special_chars_fuzzy_and_ids() -> None:
    df = pd.DataFrame({
        "Student_ID": ["001", "002", "003", "004"],
        "Total Sales ($)": [1000, 1500, 2000, 2500],
        "% Growth / YoY": ["10%", "15%", "12%", "20%"],
        "Region [Zone]": ["North", "South", "North", "East"],
    })
    res = resolve_columns_in_query("What is total sales across region?", list(df.columns))
    assert res["primary_metric"] == "Total Sales ($)"
    assert res["primary_dimension"] == "Region [Zone]"
    assert "Student_ID" not in res["matched_numeric"]

    fuzzy = resolve_columns_in_query("Average revnue", ["Region", "Revenue", "Order_ID"])
    assert fuzzy["primary_metric"] == "Revenue"


def test_ambiguous_column_triggers_clarification() -> None:
    df = pd.DataFrame({
        "Region": ["North", "South", "East", "West"],
        "Midterm_Score": [70, 80, 75, 85],
        "Final_Score": [82, 91, 88, 95],
    })
    wf = asyncio.run(run_workflow(df, "What is the average score?", use_llm=False))
    assert wf.get("clarification_needed") is True
    assert "Midterm_Score" in wf["answer"] and "Final_Score" in wf["answer"]


def test_row_level_retrieval_exact_index_filter_and_sort() -> None:
    df = pd.DataFrame({
        "Student_ID": ["001", "002", "003", "004", "005"],
        "Department": ["AIML", "CSE", "AIML", "ECE", "CSE"],
        "Final_Score": [88, 76, 95, 69, 82],
    })
    r_idx = execute_row_query(df, "Show row 3")
    assert r_idx["returned_rows"] == 1
    assert r_idx["rows"][0]["Student_ID"] == "003"
    assert r_idx["rows"][0]["Final_Score"] == 95

    r_top = execute_row_query(df, "Show top 2 rows by Final_Score")
    assert [r["Final_Score"] for r in r_top["rows"]] == [95, 88]

    r_filter = execute_row_query(df, "Show rows where Department is AIML")
    assert r_filter["total_matching_rows"] == 2
    assert all(r["Department"] == "AIML" for r in r_filter["rows"])

    wf = asyncio.run(run_workflow(df, "Show row 3", use_llm=False))
    assert "query_rows" in wf["tools_used"]
    assert "003" in wf["answer"] and "95" in wf["answer"]

    task_res = asyncio.run(execute_agent_task(AgentTaskRequest(query="Show top 2 rows by Final_Score", use_llm=False), df=df))
    assert "query_rows" in task_res.tools_used
    assert "95" in task_res.answer


def test_compact_schema_context_excludes_raw_dataset_dump() -> None:
    df = pd.DataFrame({f"col_{i}": list(range(50)) for i in range(5)})
    schema = build_compact_schema_context(df)
    prompt_text = format_schema_for_prompt(schema)
    assert "50 rows x 5 columns" in prompt_text
    assert len(prompt_text) < 2000


def test_background_task_dedup_progress_and_cancel() -> None:
    blocker = asyncio.Event()

    def slow_job(val: int, _task_id: str | None = None):
        if _task_id:
            update_task_progress(_task_id, 55, "Computing statistics")
        time.sleep(0.15)
        return {"val": val * 2}

    t1 = start_or_reuse_task("dedup:unit_test", slow_job, 21)
    t2 = start_or_reuse_task("dedup:unit_test", slow_job, 21)
    assert t1 == t2  # Duplicate concurrent request coalesced

    for _ in range(30):
        st = get_task(t1)
        if st["status"] == "done":
            break
        time.sleep(0.05)

    final_st = get_task(t1)
    assert final_st["status"] == "done"
    assert final_st["progress"] == 100
    assert final_st["result"] == {"val": 42}

    def cancellable(_task_id: str | None = None):
        time.sleep(0.3)
        return {"ok": True}

    t_cancel = start_or_reuse_task("cancel:test", cancellable)
    c_res = cancel_task(t_cancel)
    assert c_res["cancel_requested"] is True
    assert client.get("/api/v1/tasks/nonexistent_id_999").status_code == 404
