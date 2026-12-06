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
    for model_id, problem in (("truncated","protocol"),("no-finish","protocol"),("cut-off","length"),("filtered","content_filter"),("tool-round","protocol")):
        body["payload"]["model"] = model_id
        res = client.post(url, json=body, headers=auth)
        assert "workerError" in res.text and problem in res.text and "[DONE]" not in res.text, (model_id,res.text)

    body["payload"]["model"] = "valid-tool"
    res=client.post(url,json=body,headers=auth)
    assert '"finish_reason": "tool_calls"' in res.text and "[DONE]" in res.text and "workerError" not in res.text,res.text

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
        import json
        import re
        def meta_id(sse):
            found=re.search(r'event:meta\s+data:[ ]*(\{[^\n]+\})',sse)
            assert found,sse
            return json.loads(found[1])["conversationId"]
        def history(sse):
            response=client.get(server + "/api/v1/conversations/" + meta_id(sse) + "/messages")
            response.raise_for_status()
            return response.json()
        assert [item["role"] for item in history(result.text)] == ["user","assistant"]
        def create_model(model_id):
            response=client.post(server + "/api/v1/models",json={
                "name":"fixture-"+model_id,"provider":"OPENAI_COMPATIBLE","baseUrl":provider,
                "model":model_id,"apiKey":"unused-ci-credential","temperature":0.1,
                "maxTokens":20,"enabled":True})
            response.raise_for_status()
            return response.json()["id"]
        for model_id in ("truncated","no-finish","cut-off","filtered","tool-round"):
            response=client.post(server + "/api/v1/chat/stream",json={
                "agentId":agent.json()["id"],"modelId":create_model(model_id),"message":"abort fixture"})
            assert response.status_code==200 and "event:error" in response.text and "event:done" not in response.text,response.text
            assert [m["role"] for m in history(response.text)]==["user"]
            assert "event:computer_action" not in response.text
        tool=client.post(server + "/api/v1/chat/stream",json={
            "agentId":agent.json()["id"],"modelId":create_model("valid-tool"),"message":"loopback disabled tool fixture"})
        assert "event:computer_action" in tool.text and '"status":"blocked"' in tool.text and "event:done" in tool.text,tool.text
        assert [m["role"] for m in history(tool.text)]==["user","assistant"]
        before=client.get(server + "/api/v1/conversations").json()
        for bad_attachments in ([None],[""],["missing-ci-attachment"]):
            response=client.post(server + "/api/v1/chat/stream",json={
                "agentId":agent.json()["id"],"message":"invalid attachment","attachmentIds":bad_attachments})
            assert response.status_code==400,response.text
            assert client.get(server + "/api/v1/conversations").json()==before
        conversation=meta_id(result.text)
        response=client.post(server + "/api/v1/chat/stream",json={
            "agentId":agent.json()["id"],"conversationId":conversation,"message":"invalid attachment in existing conversation",
            "attachmentIds":["missing-ci-attachment"]})
        assert response.status_code==400 and [m["role"] for m in history(result.text)]==["user","assistant"],response.text
        unreachable=client.post(server + "/api/v1/models",json={
            "name":"fixture-unreachable","provider":"LM Studio","baseUrl":"http://127.0.0.1:1/v1",
            "model":"unused","apiKey":"","temperature":0.1,"maxTokens":20,"enabled":True}).json()["id"]
        response=client.post(server + "/api/v1/chat/stream",json={
            "agentId":agent.json()["id"],"modelId":unreachable,
            "message":"请核对交付日期。记录仅包含：测试已经结束，等待签字。不要猜测日期。"})
        assert "event:done" in response.text and "无法确定明确日期" in response.text,response.text
    print("LangGraph TCP smoke passed" + ("; existing AIBOT chat API passed" if server else ""))
