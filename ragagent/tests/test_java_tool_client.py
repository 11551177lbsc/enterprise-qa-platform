import json

import httpx
import pytest

from ragagent.clients.java_tool_client import JavaToolClient, JavaToolError


@pytest.mark.asyncio
async def test_tool_retries_with_the_same_invocation_and_payload(settings):
    requests = []

    async def respond(request):
        requests.append(request)
        if len(requests) == 1:
            raise httpx.ReadTimeout("response lost", request=request)
        if len(requests) == 2:
            return httpx.Response(503)
        return httpx.Response(200, json={"success": True, "data": {"id": 42}})

    client = JavaToolClient(settings, transport=httpx.MockTransport(respond))
    arguments = {"title": "回充失败", "description": "无法回到充电座"}
    result = await client.execute("create_support_ticket", arguments, "test-token", "same-invocation-id")

    assert result == {"id": 42}
    assert len(requests) == 3
    for request in requests:
        assert request.headers["X-Agent-Invocation-Id"] == "same-invocation-id"
        assert request.headers["Authorization"] == "Bearer test-token"
        assert request.method == "POST"
        assert request.url.path == "/internal/agent-tools/tickets"
        assert json.loads(request.content) == arguments


@pytest.mark.asyncio
async def test_tool_preserves_a_conflict_without_retrying(settings):
    calls = 0

    async def respond(request):
        nonlocal calls
        calls += 1
        return httpx.Response(409, json={"message": "工具调用编号已经用于不同请求内容"})

    client = JavaToolClient(settings, transport=httpx.MockTransport(respond))
    with pytest.raises(JavaToolError, match="工具调用编号已经用于不同请求内容") as error:
        await client.execute("get_support_ticket", {"ticketId": 42}, "test-token", "same-invocation-id")
    assert error.value.status_code == 409
    assert calls == 1
