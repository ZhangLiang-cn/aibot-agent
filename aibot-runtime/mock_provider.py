"""CI-only loopback provider; never package alongside the service."""
import json
import os

from fastapi import FastAPI, HTTPException, Request
from fastapi.responses import StreamingResponse

app = FastAPI()


@app.get("/healthz")
def health():
    return {"status": "mock"}


@app.post("/v1/chat/completions")
async def completion(request: Request):
    p = await request.json()
    if request.headers.get("accept") != "text/event-stream" and os.getenv("AIBOT_FIXTURE_ALLOW_DIRECT")!="1":
        raise HTTPException(409, "CI requires the Python runner, not the legacy direct path")

    async def chunks():
        case = p.get("model")
        if case == "valid-tool" and not any(m.get("role") == "tool" for m in p.get("messages", [])):
            yield "data: " + json.dumps({"choices": [{"delta": {"tool_calls": [{"index": 0,
               "id": "fixture", "function": {"name": "computer_screenshot", "arguments": "{}"}}]}}]}) + "\n\n"
            yield "data: " + json.dumps({"choices": [{"delta": {}, "finish_reason": "tool_calls"}]}) + "\n\n"
            yield "data: [DONE]\n\n"
            return
        for token in ("LangGraph", " smoke ok"):
            yield "data: " + json.dumps({"choices": [{"delta": {"content": token}}]}) + "\n\n"
        reason = {"cut-off": "length", "filtered": "content_filter"}.get(case, "stop")
        if case != "no-finish":
            yield "data: " + json.dumps({"choices": [{"delta": {}, "finish_reason": reason}]}) + "\n\n"
        if case == "tool-round":
            # A tool without tool_calls finish is an invalid response, not permission to execute.
            yield "data: " + json.dumps({"choices": [{"delta": {"tool_calls": [{"index": 0,
               "id": "fixture", "function": {"name": "computer_screenshot", "arguments": "{}"}}]}}]}) + "\n\n"
        if case != "truncated":
            yield "data: " + json.dumps({"choices": [], "usage": {"total_tokens": 7}}) + "\n\n"
            yield "data: [DONE]\n\n"

    return StreamingResponse(chunks(), media_type="text/event-stream")
