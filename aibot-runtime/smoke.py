"""Exercise private runtime over TCP, and optional original public chat API."""
import os

import httpx

runtime = os.getenv("AIBOT_LANGGRAPH_URL", "http://127.0.0.1:8782")
token = os.environ["AIBOT_LANGGRAPH_TOKEN"]
provider = "http://127.0.0.1:8783/v1"
body = {"endpoint": provider + "/chat/completions", "provider_key": "unused-ci-credential",
        "payload": {"model": "demo", "messages": [{"role": "user", "content": "smoke"}]}}
url = runtime + "/internal/v1/model-round"
auth = {"Authorization": "Bearer " + token}
with httpx.Client(trust_env=False, timeout=30) as client:
    assert client.get(runtime + "/healthz").json()["engine"] == "langgraph"
    assert client.post(url, json=body).status_code == 401
    res = client.post(url, json=body, headers=auth)
    assert res.status_code == 200 and "[DONE]" in res.text and "LangGraph" in res.text
    bad = dict(body, endpoint="http://10.0.0.1/v1/chat/completions")
    assert client.post(url, json=bad, headers=auth).status_code == 400
    bad = {**body, "bogus": "must-not-be-echoed"}
    response = client.post(url, json=bad, headers=auth)
    assert response.status_code == 422 and "must-not-be-echoed" not in response.text
    body["payload"]["model"] = "truncated"
    res = client.post(url, json=body, headers=auth)
    assert "workerError" in res.text and "[DONE]" not in res.text

    server = os.getenv("AIBOT_SMOKE_PUBLIC_URL")
    if server:
        model = client.post(server + "/api/v1/models", json={
            "name": "ci-model", "provider": "OPENAI_COMPATIBLE", "baseUrl": provider,
            "model": "demo", "apiKey": "unused-ci-credential", "temperature": 0.1,
            "maxTokens": 20, "enabled": True})
        model.raise_for_status()
        agent = client.post(server + "/api/v1/agents", json={
            "name": "ci-agent", "description": "", "avatar": "", "systemPrompt": "Answer with the CI fixture.",
            "modelProfileId": model.json()["id"]})
        agent.raise_for_status()
        result = client.post(server + "/api/v1/chat/stream",
                             json={"agentId": agent.json()["id"], "message": "smoke", "mode": "chat"})
        assert result.status_code == 200 and "event:done" in result.text and "LangGraph smoke ok" in result.text, result.text
    print("LangGraph TCP smoke passed" + ("; existing AIBOT chat API passed" if server else ""))
