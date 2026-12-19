from __future__ import annotations

import re
from dataclasses import dataclass

from ragagent.schemas.agent import ResolutionOutcome


@dataclass(frozen=True)
class SupportGuidance:
    outcome: ResolutionOutcome
    reason: str
    steps: tuple[str, ...]
    category: str = "DEVICE"
    priority: str = "MEDIUM"


_HAZARD = re.compile(r"冒[白黑灰浓]?烟|起火|着火|烧焦味|焦糊味|打火花|电火花|漏电|触电|鼓包")
_NON_INCIDENT_PREFIX = re.compile(r"(?:没有|没|未见|未出现|并未|不会|会不会|防止|预防|避免|担心|如果|万一|假如)[^，。！？；,!?;]{0,5}$")
_ERROR_CODE = re.compile(r"(?:故障码|错误码|报错|显示|提示)[^，。！？；,!?;]{0,5}(?<![A-Za-z0-9])E\s*[-－]?\s*\d{1,4}(?![A-Za-z0-9])", re.IGNORECASE)
_MODEL_PROVIDED = re.compile(r"型号\s*[:：为是]\s*[A-Za-z0-9][A-Za-z0-9_-]*")
_RED_LIGHT = re.compile(r"(?:红灯|红色|.{0,4}灯.{0,6}变红)")
_REGION = re.compile(r"跨境|境外|海外|国外|外版|进口|本地|国内|国行|地区|日本|香港|美国")
_COVERAGE = re.compile(r"保修|质保|换(整机|新|货)|免费维修|免费换|保内")
_PURCHASE = re.compile(r"购买|买的|下单|订单|发票|购于")
SAFETY_STEPS = (
    "立即停止充电和使用，远离异常设备",
    "若仍在冒烟、起火或现场不安全，先撤离并联系当地消防",
    "现场安全后联系官方售后，勿重新通电或自行拆修",
)


def support_guidance(text: str) -> SupportGuidance | None:
    for hazard in _HAZARD.finditer(text):
        if not _NON_INCIDENT_PREFIX.search(text[:hazard.start()]):
            return SupportGuidance(
                ResolutionOutcome.ESCALATION_RECOMMENDED,
                "设备有疑似电气安全风险，需要人工处理。",
                SAFETY_STEPS,
                category="SAFETY",
                priority="URGENT",
            )
    if _REGION.search(text) and _PURCHASE.search(text) and _COVERAGE.search(text):
        return SupportGuidance(
            ResolutionOutcome.ESCALATION_RECOMMENDED,
            "是否符合免费维修或换机条件，需要核对购买渠道、机型和当地售后政策。",
            ("准备购买凭证、购买地和产品型号", "联系官方售后核实适用政策和处理方式"),
            category="ORDER",
        )
    model_prompt = () if _MODEL_PROVIDED.search(text) else ("提供机身铭牌或 App 上的完整产品型号",)
    if _ERROR_CODE.search(text):
        return SupportGuidance(
            ResolutionOutcome.NEEDS_CLARIFICATION,
            "仅凭当前错误码无法确认故障部件，需要核对该型号的完整提示。",
            (*model_prompt, "补充 App 的完整报错文字，以及出现错误时设备正在做什么"),
        )
    if (_RED_LIGHT.search(text) and any(word in text for word in ("坏", "故障", "原因", "说明", "代表", "为什么", "怎么"))
            and ("红灯" in text or "灯" in text)):
        return SupportGuidance(
            ResolutionOutcome.NEEDS_CLARIFICATION,
            "红灯含义会随机型和运行状态变化，当前信息无法判断电池是否故障。",
            (*model_prompt, "说明红灯是常亮还是闪烁，以及是在充电、启动还是清扫时出现",
             "如 App 有故障提示，请提供完整提示文字"),
        )
    return None
