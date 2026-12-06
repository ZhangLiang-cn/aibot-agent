"""CI-only loopback provider; never package alongside the service."""
import json

from fastapi import FastAPI, HTTPException, Request
from fastapi.responses import StreamingResponse

app = FastAPI()


@app.get("/healthz")
def health():
    return {"status": "mock"}


@app.post("/v1/chat/completions")
async def completion(request: Request):
    p = await request.json()
    if request.headers.get("accept") != "text/event-stream":
        raise HTTPException(409, "CI requires the Python runner, not the legacy direct path")

    async def chunks():
        for token in ("LangGraph", " smoke ok"):
            yield "data: " + json.dumps({"choices": [{"delta": {"content": token}}]}) + "\n\n"
        if p.get("model") != "truncated":
            yield "data: [DONE]\n\n"

    return StreamingResponse(chunks(), media_type="text/event-stream")
