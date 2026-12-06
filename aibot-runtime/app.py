"""Authenticated private model runner. No tools run in this process."""
import asyncio
import hmac
import json
import os
import re
from typing import Any, TypedDict
from urllib.parse import urlsplit

import httpx
from fastapi import FastAPI, Header, HTTPException
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse, StreamingResponse
from langgraph.config import get_stream_writer
from langgraph.graph import END, START, StateGraph
from pydantic import BaseModel, ConfigDict, Field, SecretStr

MAX_EVENT_CHARS = 2_000_000


class RoundInput(BaseModel):
    model_config = ConfigDict(extra="forbid")
    endpoint: str = Field(max_length=2048)
    provider_key: SecretStr = Field(max_length=4096)
    payload: dict[str, Any]


class Round(TypedDict, total=False):
    request: RoundInput
    prepared: dict[str, Any]
    status: int


def prepare(state: Round) -> Round:
    request = state["request"]
    p = request.payload
    d = urlsplit(request.endpoint)
    if (
        not d.hostname or d.username is not None or d.password is not None
        or d.fragment or d.query
        or d.scheme not in ("https", "http")
        or d.scheme == "http" and d.hostname not in ("127.0.0.1", "::1", "localhost")
        or not d.path.endswith("/chat/completions")
    ):
        raise ValueError("invalid provider endpoint")
    if not isinstance(p.get("model"), str) or not p["model"].strip():
        raise ValueError("model is required")
    if not isinstance(p.get("messages"), list) or not 1 <= len(p["messages"]) <= 500:
        raise ValueError("invalid messages")
    if len(json.dumps(p, ensure_ascii=False)) > 12_000_000:
        raise ValueError("model input too large")
    return {"prepared": {**p, "stream": True}}


async def run_provider(state: Round) -> Round:
    request = state["request"]
    writer = get_stream_writer()
    provider_status = 502
    try:
        timeout = httpx.Timeout(100, connect=12)
        async with asyncio.timeout(150), httpx.AsyncClient(timeout=timeout, follow_redirects=False, trust_env=False) as client:
            headers = {"Accept": "text/event-stream"}
            key = request.provider_key.get_secret_value()
            if key.strip():
                headers["Authorization"] = "Bearer " + key
            async with client.stream("POST", request.endpoint, json=state["prepared"], headers=headers) as res:
                provider_status = res.status_code
                if not res.is_success:
                    writer({"workerError": provider_status if 400 <= provider_status <= 599 else 502})
                    return {"status": provider_status}
                finish_reason = None
                tool_chunks = False
                async for line in res.aiter_lines():
                    if not line.startswith("data:"):
                        continue
                    text = line[5:].strip()
                    if not text:
                        continue
                    if text == "[DONE]":
                        if finish_reason is None or tool_chunks != (finish_reason == "tool_calls"):
                            writer({"workerError": 502, "streamProblem": "protocol"})
                            return {"status": 502}
                        writer({"done": True})
                        return {"status": 200}
                    if len(text) > MAX_EVENT_CHARS:
                        raise ValueError("event too large")
                    data = json.loads(text)
                    if not isinstance(data, dict) or not isinstance(data.get("choices"), list):
                        raise ValueError("invalid provider event")
                    choices = data["choices"]
                    if choices:
                        if finish_reason is not None or len(choices) != 1 or not isinstance(choices[0], dict):
                            raise ValueError("invalid provider choice")
                        choice = choices[0]
                        reason = choice.get("finish_reason")
                        if reason in ("length", "content_filter"):
                            writer({"workerError": 502, "streamProblem": reason})
                            return {"status": 502}
                        if reason is not None:
                            if reason not in ("stop", "tool_calls"):
                                raise ValueError("invalid finish reason")
                            finish_reason = reason
                        delta = choice.get("delta")
                        if not isinstance(delta, dict) and (finish_reason is None or delta is not None):
                            raise ValueError("invalid provider delta")
                        if isinstance(delta, dict):
                            chunks = delta.get("tool_calls")
                            if chunks is not None and not isinstance(chunks, list):
                                raise ValueError("invalid tool chunks")
                            tool_chunks = tool_chunks or bool(chunks)
                    writer({"data": {"choices": choices}})
                # Missing terminator is a failed round, not a complete answer to persist.
                writer({"workerError": 502, "streamProblem": "protocol"})
                return {"status": 502}
    except (httpx.TimeoutException, TimeoutError):
        writer({"workerError": 408})
        return {"status": 408}
    except ValueError:
        writer({"workerError": 502, "streamProblem": "protocol"})
    except httpx.HTTPError:
        writer({"workerError": 502})
    return {"status": 502}


builder = StateGraph(Round)
builder.add_node("prepare", prepare)
builder.add_node("provider_stream", run_provider)
builder.add_edge(START, "prepare")
builder.add_edge("prepare", "provider_stream")
builder.add_edge("provider_stream", END)
graph = builder.compile()

app = FastAPI(title="AIBOT LangGraph Runtime", docs_url=None, redoc_url=None, openapi_url=None)


@app.exception_handler(RequestValidationError)
async def invalid_body(_request, _exception):
    # Do not return payload/credentials in standard FastAPI validation error input fields.
    return JSONResponse({"detail": "invalid model request"}, status_code=422)


@app.get("/healthz")
def health() -> dict[str, str]:
    token = os.getenv("AIBOT_LANGGRAPH_TOKEN", "")
    if not re.fullmatch(r"[A-Za-z0-9_-]{32,256}", token):
        raise HTTPException(503, "runtime token not configured")
    return {"status": "ok", "engine": "langgraph"}


@app.post("/internal/v1/model-round")
def model_round(round_input: RoundInput, authorization: str = Header(default="")) -> StreamingResponse:
    token = os.getenv("AIBOT_LANGGRAPH_TOKEN", "")
    if not re.fullmatch(r"[A-Za-z0-9_-]{32,256}", token):
        raise HTTPException(503, "runtime token not configured")
    if not hmac.compare_digest(authorization.encode(), ("Bearer " + token).encode()):
        raise HTTPException(401, "unauthorized")
    # Prerequisite errors are returned as an HTTP error before opening an SSE stream.
    try:
        prepare({"request": round_input})
    except (ValueError, TypeError):
        raise HTTPException(400, "invalid model request") from None

    async def forward():
        async for event in graph.astream({"request": round_input}, stream_mode="custom"):
            if event.get("done"):
                yield "data: [DONE]\n\n"
            else:
                yield "data: " + json.dumps(event.get("data", event), ensure_ascii=False) + "\n\n"

    return StreamingResponse(forward(), media_type="text/event-stream", headers={"Cache-Control": "no-store"})
