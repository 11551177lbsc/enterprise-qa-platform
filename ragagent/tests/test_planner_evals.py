import json
from dataclasses import replace
from pathlib import Path
from unittest.mock import AsyncMock

import pytest

from ragagent.agent.planner import AgentPlanner
from ragagent.agent.policies import requires_approval


CASES = json.loads((Path(__file__).parents[1] / "evals" / "cases.json").read_text(encoding="utf-8"))


@pytest.mark.asyncio
@pytest.mark.parametrize("case", CASES, ids=[item["expected_tool"] for item in CASES])
async def test_planner_policy_dataset(settings, case):
    decision = await AgentPlanner(settings).plan({"input_text": case["input"], "tool_results": []})
    assert decision.tool_name == case["expected_tool"]
    assert requires_approval(decision.tool_name) is case["approval"]


@pytest.mark.asyncio
async def test_escalated_ticket_prompt_preserves_structured_fields(settings):
    decision = await AgentPlanner(settings).plan(
        {
            "input_text": (
                "请创建支持工单：\n"
                "标题：充电座出现冒烟\n"
                "优先级：URGENT\n"
                "描述：充电座通电后冒烟，已经立即断电"
            ),
            "tool_results": [],
        }
    )

    assert decision.tool_name == "create_support_ticket"
    assert decision.arguments["title"] == "充电座出现冒烟"
    assert decision.arguments["priority"] == "URGENT"
    assert decision.arguments["category"] == "SAFETY"
    assert decision.arguments["description"] == "充电座通电后冒烟，已经立即断电"


@pytest.mark.asyncio
async def test_ticket_list_is_formatted_for_people_instead_of_raw_json(settings):
    decision = await AgentPlanner(settings).plan(
        {
            "input_text": "列出我的工单",
            "tool_results": [
                {
                    "toolName": "list_support_tickets",
                    "intent": "ticket_read",
                    "data": [
                        {
                            "id": 42,
                            "title": "机器无法回充",
                            "priority": "HIGH",
                            "status": "OPEN",
                            "updatedAt": "2026-09-01T23:00:00",
                        }
                    ],
                }
            ],
        }
    )

    assert "| #42 | 机器无法回充 | HIGH | OPEN |" in decision.answer
    assert decision.resolution.outcome == "action_completed"


@pytest.mark.asyncio
async def test_explicit_ticket_command_keeps_its_id_and_status_in_auto_mode(settings, monkeypatch):
    monkeypatch.setenv("DASHSCOPE_API_KEY", "test-key")
    model = AsyncMock()
    decision = await AgentPlanner(replace(settings, planner_mode="auto"), model).plan(
        {"input_text": "关闭工单 42", "tool_results": []}
    )
    assert decision.tool_name == "update_support_ticket"
    assert decision.arguments == {"ticketId": 42, "status": "CLOSED"}
    model.ainvoke.assert_not_awaited()


def test_retrieval_eval_dataset_has_valid_sources():
    path = Path(__file__).parents[1] / "evals" / "retrieval_cases.json"
    cases = json.loads(path.read_text(encoding="utf-8"))

    assert len(cases) >= 4
    assert all(case["question"].strip() for case in cases)
    assert all(case["expected_sources"] for case in cases)


@pytest.mark.asyncio
@pytest.mark.parametrize(("question", "outcome", "phrase"), [
    ("充电座正冒白烟，先帮我创建工单", "escalation_recommended", "立即停止充电"),
    ("充电座刚才打火花，现在能重新插电吗？", "escalation_recommended", "勿重新通电"),
    ("机器人显示 E17，哪个部件坏了？", "needs_clarification", "完整产品型号"),
    ("机器型号是 XR-420，App 报错 E-17，主刷坏了吗？", "needs_clarification", "完整报错"),
    ("机器的灯有时是红色，这就说明电池坏了吗？", "needs_clarification", "常亮还是闪烁"),
    ("我从日本购买的设备能按国内保修免费换新吗？", "escalation_recommended", "购买凭证"),
    ("没有冒烟，就是吸力变弱，怎么清洁？", None, None),
    ("怎么避免充电座冒烟？", None, None),
    ("怎么从购买发票或 App 查询保修期？", None, None),
    ("扫地机器人能连接 2.4GHz WiFi 吗？", None, None),
])
async def test_support_triage_precedes_generic_retrieval(settings, question, outcome, phrase):
    decision = await AgentPlanner(settings).plan({"input_text": question, "tool_results": []})
    if outcome is None:
        assert decision.action == "tool" and decision.tool_name == "search_knowledge_base"
        return
    assert decision.action == "final"
    assert decision.resolution.outcome == outcome
    assert phrase in decision.answer
    if outcome == "needs_clarification":
        assert decision.resolution.ticketDraft is None
    if "停止充电" in decision.answer:
        assert decision.resolution.ticketDraft.priority == "URGENT"
        assert decision.resolution.ticketDraft.category == "SAFETY"
