"""Intelligent Column Resolution, Ambiguity Detection, Schema Context & Deterministic Row Retrieval.

Resolves natural-language references against actual dataset profiling metadata without
guessing unknown columns, handles spaces/special characters/duplicate names cleanly,
asks for clarification when multiple columns match ambiguously, and executes verified
row-level queries directly against DataFrames.
"""
from __future__ import annotations

import difflib
import re
from typing import Any, Dict, List, Optional, Tuple

import pandas as pd

from app.analytics.data_understanding import _col_name_matches_id, understand_dataset
from app.analytics.profiling import to_python

_SEMANTIC_ALIASES: Dict[str, Tuple[str, ...]] = {
    "revenue": ("revenue", "sales", "turnover", "raj", "राजस्व", "rajasva", "kamai", "bikri", "biki", "income"),
    "profit": ("profit", "margin", "net_income", "ebitda", "मुनाफा", "munafa", "labh", "fayda"),
    "cost": ("cost", "expense", "spend", "expenditure", "fee", "kharcha"),
    "units": ("units", "quantity", "qty", "volume", "इकाई", "ikai"),
    "region": ("region", "territory", "zone", "area", "area_name", "क्षेत्र", "ilaqa", "prant"),
    "category": ("category", "segment", "type", "class", "group", "department", "dept", "ward"),
    "date": ("date", "month", "year", "quarter", "time", "timestamp", "day", "period"),
    "score": ("score", "marks", "grade", "cgpa", "sgpa", "gpa", "rating"),
    "salary": ("salary", "wage", "pay", "compensation", "income", "ctc"),
    "temperature": ("temp", "temperature", "temp_c", "temp_f"),
}

_KNOWN_SPECIFIC_METRICS = {
    "revenue", "sales", "profit", "cost", "amount", "price", "quantity", "units",
    "units_sold", "volume", "margin", "churn", "salary", "marks", "score", "sgpa",
    "gpa", "attendance", "temperature", "rainfall", "humidity", "bmi", "blood_pressure",
    "cholesterol", "glucose", "budget", "spend", "income", "age", "tenure",
}


def normalize_token_text(text: str) -> str:
    """Normalizes spaces, punctuation, underscores, and symbols for robust matching."""
    cleaned = re.sub(r"[^a-z0-9\u0900-\u097f]+", " ", str(text).strip().lower())
    return re.sub(r"\s+", " ", cleaned).strip()


def _column_tokens(col_name: str) -> List[str]:
    norm = normalize_token_text(col_name)
    return [t for t in norm.split() if t]


def build_compact_schema_context(
    df: pd.DataFrame,
    understanding: Optional[Dict[str, Any]] = None,
    max_columns: int = 24,
) -> Dict[str, Any]:
    """
    Produces compact, token-efficient metadata describing exact column names,
    types, semantic roles, identifier status, missing %, and sample values—never
    dumping raw datasets into LLM prompts.
    """
    if understanding is None:
        understanding = understand_dataset(df, sanitize=True)

    norm_df = understanding["normalized_df"]
    profile = understanding["profile"]

    cols_compact: List[Dict[str, Any]] = []
    num_summary = profile.get("numeric_summary", {})

    for col_meta in profile.get("columns", [])[:max_columns]:
        c_name = col_meta["name"]
        entry: Dict[str, Any] = {
            "name": c_name,
            "type": col_meta.get("detected_type", "categorical"),
            "role": col_meta.get("semantic_type", "attribute"),
            "is_id": bool(col_meta.get("is_identifier")),
            "missing_pct": col_meta.get("missing_percent", 0.0),
            "unique": col_meta.get("unique_count", 0),
            "samples": col_meta.get("sample_values", [])[:3],
        }
        if c_name in num_summary:
            ns = num_summary[c_name]
            entry["stats"] = {
                "mean": ns.get("mean"),
                "min": ns.get("min"),
                "max": ns.get("max"),
            }
        cols_compact.append(entry)

    return {
        "row_count": int(profile.get("row_count", len(norm_df))),
        "column_count": int(profile.get("column_count", len(norm_df.columns))),
        "numerical_columns": profile.get("numerical_columns", []),
        "categorical_columns": profile.get("categorical_columns", []),
        "datetime_columns": profile.get("datetime_columns", []),
        "identifier_columns": profile.get("identifier_columns", []),
        "columns": cols_compact,
    }


def format_schema_for_prompt(schema: Dict[str, Any]) -> str:
    """Formats compact schema metadata as concise bullet lines for Ollama prompts."""
    lines = [
        f"Dataset Size: {schema.get('row_count', 0):,} rows x {schema.get('column_count', 0)} columns",
        f"Numeric Measures: {', '.join(schema.get('numerical_columns', [])) or 'none'}",
        f"Categorical/Boolean Dimensions: {', '.join(schema.get('categorical_columns', [])) or 'none'}",
        f"Datetime Columns: {', '.join(schema.get('datetime_columns', [])) or 'none'}",
        f"Identifier Columns (do not aggregate): {', '.join(schema.get('identifier_columns', [])) or 'none'}",
        "Columns Metadata:",
    ]
    for col in schema.get("columns", []):
        samples = ", ".join(repr(s) for s in col.get("samples", [])[:2])
        stat_str = ""
        if col.get("stats"):
            st = col["stats"]
            stat_str = f", mean={st.get('mean')}, range=[{st.get('min')}, {st.get('max')}]"
        id_tag = " [ID]" if col.get("is_id") else ""
        lines.append(
            f"- {col['name']}{id_tag} ({col['type']}/{col['role']}, missing={col['missing_pct']}%, unique={col['unique']}{stat_str}; ex: [{samples}])"
        )
    return "\n".join(lines)


def _score_column_against_query(col_name: str, q_raw: str, q_norm: str, q_tokens: List[str]) -> Tuple[float, str]:
    """Returns (confidence_score 0..1, match_reason)."""
    c_raw = str(col_name).strip().lower()
    c_norm = normalize_token_text(col_name)
    c_tokens = _column_tokens(col_name)
    if not c_norm:
        return 0.0, ""

    # 1. Exact column name in query with boundary protection
    if re.search(rf"(?<![a-z0-9_]){re.escape(c_raw)}(?![a-z0-9_])", q_raw):
        return 1.0, "exact"

    # 2. Normalized multi-token match (handles underscores/spaces/symbols like "Total Sales ($)")
    if len(c_norm) >= 2 and re.search(rf"(?<![a-z0-9]){re.escape(c_norm)}(?![a-z0-9])", q_norm):
        return 0.96, "normalized"

    # 3. Substring containment (e.g. col_name contains spaces/digits like "Revenue_2")
    if len(c_norm) >= 3 and c_norm in q_norm:
        return 0.90, "substring"

    # 4. Multilingual / semantic alias match
    for canonical, aliases in _SEMANTIC_ALIASES.items():
        if any(a in q_tokens or a in q_raw for a in aliases):
            if canonical in c_tokens or c_norm == canonical or any(a in c_tokens for a in aliases):
                return 0.82, f"alias:{canonical}"

    # 5. Token overlap + fuzzy similarity (handles typos like "revnue" -> "Revenue")
    q_meaningful = [t for t in q_tokens if len(t) >= 3]
    if c_tokens and q_meaningful:
        overlap = set(c_tokens) & set(q_meaningful)
        if overlap:
            ratio = len(overlap) / max(len(c_tokens), 1)
            return round(0.65 + 0.2 * ratio, 3), "token_overlap"

        best_fuzzy = 0.0
        for qt in q_meaningful:
            for ct in c_tokens:
                sim = difflib.SequenceMatcher(None, qt, ct).ratio()
                if sim > best_fuzzy:
                    best_fuzzy = sim
        if best_fuzzy >= 0.80:
            return round(0.62 * best_fuzzy + 0.25, 3), "fuzzy"

    return 0.0, ""


def resolve_columns_in_query(
    question: str,
    columns: List[str],
    profile: Optional[Dict[str, Any]] = None,
) -> Dict[str, Any]:
    """
    Resolves numeric measures, categorical/boolean dimensions, datetime columns, and
    row-filter candidates from natural-language questions, detecting ambiguous column
    matches cleanly instead of picking silently.
    """
    q_raw = question.lower().strip()
    q_norm = normalize_token_text(question)
    q_tokens = [t for t in q_norm.split() if t]

    num_cols = set((profile or {}).get("numerical_columns", []))
    cat_cols = set((profile or {}).get("categorical_columns", []) + (profile or {}).get("boolean_columns", []))
    dt_cols = set((profile or {}).get("datetime_columns", []))
    id_cols = set((profile or {}).get("identifier_columns", []))
    const_cols = set((profile or {}).get("constant_columns", []))

    scored: List[Tuple[str, float, str]] = []
    for col in columns:
        score, reason = _score_column_against_query(str(col), q_raw, q_norm, q_tokens)
        if score > 0:
            scored.append((str(col), score, reason))

    # Sort highest score, then longer column name so "units_sold" beats "units"
    scored.sort(key=lambda item: (item[1], len(item[0])), reverse=True)

    matched_nums = [(c, s, r) for c, s, r in scored if (c in num_cols or (not num_cols and not _col_name_matches_id(c))) and c not in id_cols]
    matched_cats = [(c, s, r) for c, s, r in scored if c in cat_cols and c not in id_cols]
    matched_dts = [(c, s, r) for c, s, r in scored if c in dt_cols]
    matched_ids = [(c, s, r) for c, s, r in scored if c in id_cols or (not id_cols and _col_name_matches_id(c))]

    # When called with column names only (profile=None), separate obvious dimension matches from primary metric
    if not profile and scored:
        dim_aliases = set(_SEMANTIC_ALIASES["region"] + _SEMANTIC_ALIASES["category"] + ("zone", "segment", "city", "country", "state", "department", "ward"))
        inferred_cats = []
        inferred_nums = []
        for c, s, r in scored:
            if _col_name_matches_id(c):
                continue
            toks = set(_column_tokens(c))
            if (toks & dim_aliases) or r in {"alias:region", "alias:category"}:
                inferred_cats.append((c, s, r))
            else:
                inferred_nums.append((c, s, r))
        if inferred_cats:
            matched_cats = inferred_cats
        elif len(inferred_nums) >= 2:
            matched_cats = inferred_nums[1:]
        if inferred_nums:
            matched_nums = inferred_nums

    # Ambiguity check: did a token/alias match multiple non-exact candidates in same role nearly equally?
    ambiguous_groups: List[Dict[str, Any]] = []
    for role_label, bucket in (("metric", matched_nums), ("dimension", matched_cats)):
        if len(bucket) >= 2:
            top_col, top_s, top_r = bucket[0]
            # If top hit was an exact explicit full column match ("Revenue_2" or "Final_Score"), it's unambiguous!
            if top_r == "exact" and bucket[1][1] < 0.99:
                continue
            close_ties = [c for c, s, _ in bucket if (top_s - s) <= 0.06 and s >= 0.72]
            if len(close_ties) >= 2:
                # Only treat as ambiguous if those tied columns were NOT individually explicitly named
                explicit_named = [c for c in close_ties if re.search(rf"(?<![a-z0-9_]){re.escape(c.lower())}(?![a-z0-9_])", q_raw)]
                if len(explicit_named) < 2 and len(explicit_named) == 0:
                    ambiguous_groups.append({
                        "role": role_label,
                        "candidates": close_ties[:5],
                    })

    # Detect explicitly named unknown metric token (e.g. "units_sold" not in dataset)
    unknown_metric_terms: List[str] = []
    if not matched_nums:
        # Check hyphenated/underscored unknown metric tokens in question like cryptocurrency_yield or units_sold
        underscore_terms = re.findall(r"\b[a-z]+_[a-z0-9_]+\b", q_raw)
        col_lows = {str(c).lower() for c in columns}
        col_norms = {normalize_token_text(str(c)) for c in columns}
        for ut in underscore_terms:
            if ut not in col_lows and normalize_token_text(ut) not in col_norms:
                unknown_metric_terms.append(ut)
        for kw in _KNOWN_SPECIFIC_METRICS:
            if re.search(rf"\b{re.escape(kw)}\b", q_raw) and not any(kw in normalize_token_text(str(c)) for c in columns if str(c) not in id_cols):
                unknown_metric_terms.append(kw)

    clarification_question = None
    if ambiguous_groups:
        g0 = ambiguous_groups[0]
        cands_str = ", ".join(f"'{c}'" for c in g0["candidates"])
        clarification_question = (
            f"Multiple columns match your {g0['role']} reference ({cands_str}). "
            f"Which exact column should I analyze?"
        )

    return {
        "primary_metric": matched_nums[0][0] if matched_nums else None,
        "secondary_metric": matched_nums[1][0] if len(matched_nums) > 1 else None,
        "primary_dimension": matched_cats[0][0] if matched_cats else (matched_dts[0][0] if matched_dts else None),
        "primary_datetime": matched_dts[0][0] if matched_dts else None,
        "primary_identifier": matched_ids[0][0] if matched_ids else None,
        "matched_numeric": [c for c, _, _ in matched_nums],
        "matched_categorical": [c for c, _, _ in matched_cats],
        "matched_datetime": [c for c, _, _ in matched_dts],
        "matched_identifiers": [c for c, _, _ in matched_ids],
        "excluded_constants": sorted(const_cols),
        "ambiguous": bool(ambiguous_groups),
        "ambiguous_groups": ambiguous_groups,
        "clarification_question": clarification_question,
        "unknown_metric_terms": list(dict.fromkeys(unknown_metric_terms)),
    }


def _parse_value_token(raw_val: str) -> str:
    return raw_val.strip().strip("'\"").rstrip("?.!,;")


def execute_row_query(
    df: pd.DataFrame,
    question: str = "",
    limit: int = 10,
    profile: Optional[Dict[str, Any]] = None,
) -> Dict[str, Any]:
    """
    Deterministically retrieves real records from the active DataFrame matching row-level
    requests (specific row number, first/last N, sorted top/bottom N, or column filters).
    Never invents or fabricates sample rows.
    """
    if df is None or df.empty:
        return {"rows": [], "total_matching_rows": 0, "returned_rows": 0, "query_mode": "empty", "note": "Dataset is empty."}

    q = (question or "").strip()
    q_low = q.lower()
    cols = [str(c) for c in df.columns]
    working = df.copy()
    applied_filters: List[str] = []
    mode = "sample"

    # Extract requested N limit (bounded 1..25)
    m_limit = re.search(r"\b(?:first|top|last|bottom|show|get|display|find|fetch)\s+(\d{1,2})\s+(?:rows?|records?|entries|items)\b", q_low)
    if m_limit:
        limit = max(1, min(25, int(m_limit.group(1))))
    elif re.search(r"\b(?:top|bottom|highest|lowest)\s+(\d{1,2})\b", q_low):
        limit = max(1, min(25, int(re.search(r"\b(?:top|bottom|highest|lowest)\s+(\d{1,2})\b", q_low).group(1))))
    limit = max(1, min(25, limit))

    # 1. Explicit row index lookup: "row 5", "record #10", "row number 3"
    m_row = re.search(r"\b(?:row|record|line)\s*(?:number|num|no|#)?\s*(\d+)\b", q_low)
    if m_row and not re.search(r"\b(?:first|last|top|bottom)\s+\d+\s+(?:rows?|records?)\b", q_low):
        row_num_1based = int(m_row.group(1))
        total = len(working)
        if row_num_1based < 1 or row_num_1based > total:
            return {
                "rows": [],
                "columns": cols,
                "total_matching_rows": 0,
                "returned_rows": 0,
                "query_mode": "row_index",
                "error": f"Row {row_num_1based} is out of range (dataset has {total:,} rows, valid 1..{total}).",
            }
        rec = {str(k): to_python(v) for k, v in working.iloc[row_num_1based - 1].to_dict().items()}
        rec["_row_number"] = row_num_1based
        return {
            "rows": [rec],
            "columns": cols,
            "total_matching_rows": 1,
            "returned_rows": 1,
            "query_mode": "row_index",
            "applied_filters": [f"row_number == {row_num_1based}"],
        }

    # 2. Value-based filtering: "<col> (=|is|equals|>|<|>=|<=) <val>" or identifier lookup
    col_candidates_sorted = sorted(cols, key=lambda c: len(c), reverse=True)
    for col in col_candidates_sorted:
        c_low = col.lower()
        c_norm = normalize_token_text(col)
        # Numeric comparison filter: col > 100 / col <= 50
        num_pat = rf"(?:{re.escape(c_low)}|{re.escape(c_norm)})\s*(>=|<=|>|<|=|==|equals?|is)\s*([-+]?[\d,]+(?:\.\d+)?)"
        m_num = re.search(num_pat, q_low)
        if m_num:
            op = m_num.group(1)
            val_num = float(m_num.group(2).replace(",", ""))
            series_num = pd.to_numeric(working[col], errors="coerce")
            if op in (">",):
                working = working[series_num > val_num]
            elif op in (">=",):
                working = working[series_num >= val_num]
            elif op in ("<",):
                working = working[series_num < val_num]
            elif op in ("<=",):
                working = working[series_num <= val_num]
            else:
                working = working[series_num == val_num]
            applied_filters.append(f"{col} {op} {val_num}")
            mode = "filtered"
            continue

        # Categorical/ID equality filter: "where Region is North" or "Student_ID 005" or "Region = 'East'"
        str_pat = rf"(?:{re.escape(c_low)}|{re.escape(c_norm)})\s*(?:=|==|is|equals|of|:)?\s*['\"]?([a-z0-9._-]+)['\"]?"
        for m_str in re.finditer(str_pat, q_low):
            candidate_val = _parse_value_token(m_str.group(1))
            if not candidate_val or candidate_val in {"is", "in", "by", "and", "or", "the", "rows", "row", "records", "ascending", "descending"}:
                continue
            # Match only if the candidate value actually exists in the column!
            col_str = working[col].astype(str).str.strip()
            exact_mask = col_str.str.lower() == candidate_val.lower()
            if exact_mask.any():
                working = working[exact_mask]
                applied_filters.append(f"{col} == {candidate_val}")
                mode = "filtered"
                break

    total_matching = int(len(working))

    # 3. Last N / Tail vs Sorted Top/Bottom N vs First N
    if re.search(r"\blast\s+\d*\s*(?:rows?|records?)|\btail\b", q_low):
        subset = working.tail(limit)
        mode = "tail"
    else:
        resolved = resolve_columns_in_query(q, cols, profile=profile)
        sort_col = resolved.get("primary_metric")
        if sort_col and sort_col in working.columns and any(k in q_low for k in ("top", "highest", "largest", "biggest", "max", "best", "lowest", "smallest", "worst", "min")):
            asc = any(k in q_low for k in ("lowest", "smallest", "worst", "min", "bottom"))
            num_key = pd.to_numeric(working[sort_col], errors="coerce")
            sorted_idx = num_key.sort_values(ascending=asc, na_position="last").index
            subset = working.loc[sorted_idx].head(limit)
            applied_filters.append(f"sorted by {sort_col} ({'asc' if asc else 'desc'})")
            mode = "sorted"
        else:
            subset = working.head(limit)
            if not applied_filters:
                mode = "head"

    records = []
    for idx, row in subset.iterrows():
        rec = {str(k): to_python(v) for k, v in row.to_dict().items()}
        rec["_row_number"] = int(idx) + 1 if isinstance(idx, (int,)) else str(idx)
        records.append(rec)

    return {
        "rows": records,
        "columns": cols,
        "total_matching_rows": total_matching,
        "returned_rows": len(records),
        "query_mode": mode,
        "applied_filters": applied_filters,
    }
