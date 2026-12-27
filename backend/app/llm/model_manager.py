import asyncio
from typing import Any, AsyncGenerator, Dict, List

from app.core.config import settings
from app.llm.ollama_client import OllamaClient, OllamaUnavailableError, ollama_client


class ModelManager:
    def __init__(self, client: OllamaClient | None = None):
        self.client = client or ollama_client
        self._semaphore = asyncio.Semaphore(settings.LLM_MAX_CONCURRENT_REQUESTS)

    async def status(self) -> Dict[str, Any]:
        health = await self.client.health()
        active = settings.DEFAULT_MODEL
        active_base = active.split(":")[0]
        raw_models = health.get("models", [])
        normalized_models: List[Dict[str, Any]] = []
        available = False
        for m in raw_models:
            if isinstance(m, dict):
                normalized_models.append(m)
                name = str(m.get("name") or "")
            else:
                name = str(m)
                normalized_models.append({"name": name})
            if name == active or name.startswith(active_base):
                available = True
        return {
            "available": health.get("available", False),
            "active_model": active,
            "active_model_installed": available,
            "installed_models": normalized_models,
            "error": health.get("error"),
        }

    async def list_models(self) -> List[str]:
        return await self.client.list_models()

    async def generate(
        self,
        prompt: str,
        system: str | None = None,
        format_json: bool | Dict[str, Any] = False,
        temperature: float = 0.2,
        max_tokens: int = 512,
        num_ctx: int | None = None,
    ) -> str:
        try:
            async with self._semaphore:
                return await self.client.generate(
                    prompt=prompt, system=system, format_json=format_json,
                    temperature=temperature, max_tokens=max_tokens, num_ctx=num_ctx,
                )
        except OllamaUnavailableError:
            return ""

    async def generate_stream(
        self,
        prompt: str,
        system: str | None = None,
        temperature: float = 0.2,
        max_tokens: int = 512,
        num_ctx: int | None = None,
    ) -> AsyncGenerator[str, None]:
        try:
            async with self._semaphore:
                async for chunk in self.client.generate_stream(
                    prompt=prompt, system=system,
                    temperature=temperature, max_tokens=max_tokens, num_ctx=num_ctx,
                ):
                    yield chunk
        except OllamaUnavailableError:
            return

    async def chat_stream(
        self,
        messages: List[Dict[str, str]],
        temperature: float = 0.2,
        max_tokens: int = 1024,
    ) -> AsyncGenerator[str, None]:
        try:
            async with self._semaphore:
                async for chunk in self.client.chat_stream(
                    messages=messages,
                    temperature=temperature, max_tokens=max_tokens,
                ):
                    yield chunk
        except OllamaUnavailableError:
            return


model_manager = ModelManager()
