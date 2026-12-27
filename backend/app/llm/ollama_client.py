import json
import logging
import os
import time
from typing import Any, AsyncGenerator, Dict, List, Optional

import httpx

from app.core.config import settings

logger = logging.getLogger(__name__)


class OllamaUnavailableError(RuntimeError):
    pass


def _build_ollama_options(
    temperature: float,
    max_tokens: int,
    num_ctx: Optional[int] = None,
) -> Dict[str, Any]:
    cpu_cap = max(2, (os.cpu_count() or 6))
    threads = min(settings.LLM_NUM_THREADS, cpu_cap)
    opts: Dict[str, Any] = {
        "temperature": temperature,
        "num_predict": max_tokens,
        "num_ctx": num_ctx or settings.LLM_CONTEXT_TOKENS,
        "num_thread": threads,
    }
    if settings.LLM_NUM_GPU >= 0:
        opts["num_gpu"] = settings.LLM_NUM_GPU
    return opts


class OllamaClient:
    def __init__(self, base_url: Optional[str] = None, timeout: Optional[float] = None):
        self.base_url = (base_url or settings.OLLAMA_BASE_URL).rstrip("/")
        self.timeout = timeout or settings.LLM_REQUEST_TIMEOUT_SECONDS

    async def health(self) -> Dict[str, Any]:
        try:
            async with httpx.AsyncClient(timeout=5.0) as client:
                response = await client.get(f"{self.base_url}/api/tags")
                response.raise_for_status()
                return {"available": True, "models": response.json().get("models", [])}
        except Exception as exc:
            return {"available": False, "error": str(exc), "models": []}

    async def list_models(self) -> List[str]:
        health = await self.health()
        return [m.get("name", "") for m in health.get("models", []) if m.get("name")]

    async def generate(
        self,
        prompt: str,
        model: Optional[str] = None,
        system: Optional[str] = None,
        temperature: float = 0.2,
        max_tokens: int = 512,
        format_json: bool | Dict[str, Any] = False,
        num_ctx: Optional[int] = None,
    ) -> str:
        payload: Dict[str, Any] = {
            "model": model or settings.DEFAULT_MODEL,
            "prompt": prompt,
            "stream": False,
            "think": settings.LLM_ENABLE_THINKING,
            "keep_alive": settings.LLM_KEEP_ALIVE,
            "options": _build_ollama_options(temperature=temperature, max_tokens=max_tokens, num_ctx=num_ctx),
        }
        if system:
            payload["system"] = system
        if format_json:
            payload["format"] = format_json if isinstance(format_json, dict) else "json"

        t0 = time.perf_counter()
        try:
            async with httpx.AsyncClient(timeout=httpx.Timeout(self.timeout, connect=5.0)) as client:
                response = await client.post(f"{self.base_url}/api/generate", json=payload)
                response.raise_for_status()
                data = response.json()
                logger.info("Ollama generate (%s) completed in %.2fs", payload["model"], time.perf_counter() - t0)
                return data.get("response", "")
        except httpx.HTTPError as exc:
            logger.warning("Ollama generate failed after %.2fs: %s", time.perf_counter() - t0, exc)
            raise OllamaUnavailableError(f"Ollama request failed: {exc}") from exc

    async def generate_stream(
        self,
        prompt: str,
        model: Optional[str] = None,
        system: Optional[str] = None,
        temperature: float = 0.2,
        max_tokens: int = 512,
        num_ctx: Optional[int] = None,
    ) -> AsyncGenerator[str, None]:
        payload: Dict[str, Any] = {
            "model": model or settings.DEFAULT_MODEL,
            "prompt": prompt,
            "stream": True,
            "think": settings.LLM_ENABLE_THINKING,
            "keep_alive": settings.LLM_KEEP_ALIVE,
            "options": _build_ollama_options(temperature=temperature, max_tokens=max_tokens, num_ctx=num_ctx),
        }
        if system:
            payload["system"] = system

        try:
            async with httpx.AsyncClient(timeout=httpx.Timeout(self.timeout, connect=5.0)) as client:
                async with client.stream("POST", f"{self.base_url}/api/generate", json=payload) as response:
                    response.raise_for_status()
                    async for line in response.aiter_lines():
                        if not line:
                            continue
                        try:
                            data = json.loads(line)
                            chunk = data.get("response", "")
                            if chunk:
                                yield chunk
                            if data.get("done", False):
                                break
                        except Exception:
                            continue
        except httpx.HTTPError as exc:
            raise OllamaUnavailableError(f"Ollama stream failed: {exc}") from exc

    async def chat(
        self,
        messages: List[Dict[str, str]],
        model: Optional[str] = None,
        temperature: float = 0.2,
        max_tokens: int = 512,
        format_json: bool | Dict[str, Any] = False,
        num_ctx: Optional[int] = None,
    ) -> str:
        payload: Dict[str, Any] = {
            "model": model or settings.DEFAULT_MODEL,
            "messages": messages,
            "stream": False,
            "think": settings.LLM_ENABLE_THINKING,
            "keep_alive": settings.LLM_KEEP_ALIVE,
            "options": _build_ollama_options(temperature=temperature, max_tokens=max_tokens, num_ctx=num_ctx),
        }
        if format_json:
            payload["format"] = format_json if isinstance(format_json, dict) else "json"

        t0 = time.perf_counter()
        try:
            async with httpx.AsyncClient(timeout=httpx.Timeout(self.timeout, connect=5.0)) as client:
                response = await client.post(f"{self.base_url}/api/chat", json=payload)
                response.raise_for_status()
                data = response.json()
                logger.info("Ollama chat (%s) completed in %.2fs", payload["model"], time.perf_counter() - t0)
                return data.get("message", {}).get("content", "")
        except httpx.HTTPError as exc:
            logger.warning("Ollama chat failed after %.2fs: %s", time.perf_counter() - t0, exc)
            raise OllamaUnavailableError(f"Ollama chat failed: {exc}") from exc

    async def chat_stream(
        self,
        messages: List[Dict[str, str]],
        model: Optional[str] = None,
        temperature: float = 0.2,
        max_tokens: int = 512,
        num_ctx: Optional[int] = None,
    ) -> AsyncGenerator[str, None]:
        payload: Dict[str, Any] = {
            "model": model or settings.DEFAULT_MODEL,
            "messages": messages,
            "stream": True,
            "think": settings.LLM_ENABLE_THINKING,
            "keep_alive": settings.LLM_KEEP_ALIVE,
            "options": _build_ollama_options(temperature=temperature, max_tokens=max_tokens, num_ctx=num_ctx),
        }
        try:
            async with httpx.AsyncClient(timeout=httpx.Timeout(self.timeout, connect=5.0)) as client:
                async with client.stream("POST", f"{self.base_url}/api/chat", json=payload) as response:
                    response.raise_for_status()
                    async for line in response.aiter_lines():
                        if not line:
                            continue
                        try:
                            data = json.loads(line)
                            chunk = data.get("message", {}).get("content", "")
                            if chunk:
                                yield chunk
                            if data.get("done", False):
                                break
                        except Exception:
                            continue
        except httpx.HTTPError as exc:
            raise OllamaUnavailableError(f"Ollama chat stream failed: {exc}") from exc


ollama_client = OllamaClient()
