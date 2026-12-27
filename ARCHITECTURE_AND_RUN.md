# Analyticx AI — Enterprise Architecture & Local/Docker Startup Guide

## Architecture Overview

1. **Java 21 + Spring Boot 3.4.3 Primary Gateway (`backend-java/`, port `8080`)**
   - Layered design: `Controller -> Service -> Repository -> Database` (`com.analyticx.ai.*`).
   - Owns authentication & JWT/RBAC verification (`JwtTokenService`, `JwtAuthenticationFilter`), per-user sliding-window rate limiting (`RateLimitingFilter`), secure multipart file storage with path-traversal protection (`StorageSecurityService`), dataset ownership isolation (`DatasetOrchestrationService`), asynchronous background job orchestration (`JobOrchestrationService`, `JobExecutionWorker`), Resilience4j circuit breakers/bulkheads/retries (`PythonAnalyticsClient`), bounded Ollama AI concurrency (`AiOrchestrationService`), and Spring Boot Actuator diagnostics (`/actuator/health`, `/actuator/metrics`, `/api/v1/system/diagnostics`).
   - Full asynchronous job state machine:
     `QUEUED -> VALIDATING -> PROFILING -> CLEANING -> ANALYZING -> AI_PROCESSING -> GENERATING_VISUALIZATIONS -> COMPLETED / FAILED / CANCELLED`
   - Real-time job updates over Server-Sent Events (`/api/v1/jobs/{jobId}/events`) and WebSocket (`/ws/jobs/{jobId}`), backed by persisted `job_execution_history` and `analysis_results`.
   - Flyway migrations:
     - `local` profile: H2 (`MODE=PostgreSQL`) in `./data/analyticx_gateway` + local `PriorityBlockingQueue` dispatcher + bounded TTL cache + striped locks.
     - `prod` profile: PostgreSQL + Redis cache/locks + RabbitMQ priority queue & dead-letter exchange/queue (`analyticx.jobs.dlx` / `analyticx.jobs.dlq`).

2. **Python FastAPI Analytics & ML Microservice (`backend/`, port `8001`)**
   - Handles deterministic data parsing, universal schema understanding, `column_resolver` (exact, normalized, alias, fuzzy matching + ambiguity detection + row queries), Pandas/NumPy/SciPy EDA, outlier analysis, cleaning transformations, visualizations, forecasting, simulation, SQL studio, and report generation.
   - Enforces optional `X-Internal-Service-Token` check when `INTERNAL_SERVICE_TOKEN` is configured.
   - Ollama (`qwen3:4b-instruct` at `http://127.0.0.1:11434`) tuned for CPU-only 16 GB RAM hosts (`num_gpu=0`, `num_thread=6`, `num_ctx=3072`, `think=false`, max concurrency = 1).

3. **React + Vite Frontend (`frontend/`, port `5173`)**
   - Proxies `/api`, `/ws`, and `/actuator` traffic to `http://localhost:8080`.
   - Uses `jobService` (SSE + adaptive polling fallback), `AsyncJobProgressBar`, upload progress bars, and `ErrorBoundary` recovery.

---

## Single-Command Windows Local Startup

Ensure Python, Node.js, and Ollama (`http://127.0.0.1:11434`) are installed. From `e:\Analyticx AI`:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\start_analyticx.ps1
```

Or double-click / run:

```cmd
start_analyticx.bat
```

Stop all stack processes cleanly:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\start_analyticx.ps1 -Stop
```

---

## Docker Compose Stack (PostgreSQL + Redis + RabbitMQ + Python + Java)

Copy `.env.example` to `.env`, set secrets (`JWT_SECRET`, `INTERNAL_SERVICE_TOKEN`, `POSTGRES_PASSWORD`, `RABBITMQ_PASSWORD`), then run:

```bash
docker compose up --build -d
```

Health checks:
- Java Gateway: `http://localhost:8080/actuator/health`
- Gateway Diagnostics: `http://localhost:8080/api/v1/system/diagnostics`
- Python Microservice: `http://127.0.0.1:8001/health`
- Frontend UI: `http://localhost:5173`
