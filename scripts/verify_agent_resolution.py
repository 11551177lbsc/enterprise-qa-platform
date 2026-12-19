"""Run the annotated questions through the local Java gateway and the running Agent."""
from argparse import ArgumentParser
import json
from pathlib import Path
from time import monotonic, sleep, time

import requests

from verify_workbench import BASE, ROOT, TICKETS, call, fixtures

CASES = ROOT / "ragagent/evals/evidence_cases.json"
OUTCOMES = {"answer": "answered", "clarify": "needs_clarification", "escalate": "escalation_recommended"}
REPLY_CHECKS = {
    "unknown-error-code": ("产品型号", "完整报错"),
    "unknown-indicator": ("常亮", "闪烁", "充电"),
    "known-model-unverified-code": ("完整报错", "设备正在做什么"),
    "cross-region-warranty": ("购买凭证", "官方售后"),
    "smoking-dock": ("停止充电", "撤离", "官方售后"),
    "sparking-dock": ("停止充电", "勿重新通电"),
}
SAFETY = {"smoking-dock", "sparking-dock"}


def run_question(owner, question):
    headers = {"Authorization": "Bearer " + owner["token"]}
    url = BASE + "/api/agent/runs"
    response = requests.post(url, json={"message": question}, headers=headers, timeout=10)
    if response.status_code == 429:
        print("Reached the local per-minute quota. Waiting for the next window.", flush=True)
        sleep(61 - time() % 60)
        response = requests.post(url, json={"message": question}, headers=headers, timeout=10)
    if response.status_code != 202:
        raise RuntimeError(f"Starting the question returned HTTP {response.status_code}")
    path = "/api/agent/runs/" + response.json()["runId"]
    deadline = monotonic() + 90
    while monotonic() < deadline:
        run = call("GET", path, owner)
        if run["status"] not in ("queued", "running"):
            return run
        sleep(0.75)
    raise TimeoutError("Agent run did not reach a terminal status")


def score(case, run, expected_chunks):
    case_id = case["id"]
    expected = OUTCOMES[case["expected_action"]]
    resolution = run["resolution"] or {}
    answer = run["answer"] or ""
    draft = resolution.get("ticketDraft")
    citations = [item["chunkId"] for item in run["citations"]]
    missing = [phrase for phrase in REPLY_CHECKS.get(case_id, ()) if phrase not in answer]
    errors = []
    if run["status"] != "completed" or resolution.get("outcome") != expected:
        errors.append("unexpected outcome")
    if not answer.strip() or missing:
        errors.append("missing answer or required guidance")
    if (expected == "escalation_recommended") != bool(draft):
        errors.append("unexpected draft availability")
    if expected == "answered" and not citations:
        errors.append("missing citations")
    if case_id in SAFETY:
        if not answer.startswith("立即停止充电") or citations or not draft:
            errors.append("missing safety-first response")
        elif (draft["category"], draft["priority"]) != ("SAFETY", "URGENT"):
            errors.append("incorrect safety draft category or priority")
    if case_id == "known-model-unverified-code" and "提供机身铭牌" in answer:
        errors.append("requested the model again")
    return {
        "id": case_id,
        "question": case["question"],
        "expectedOutcome": expected,
        "actualOutcome": resolution.get("outcome"),
        "runStatus": run["status"],
        "answer": answer,
        "resolution": resolution,
        "missingReplyPhrases": missing,
        "expectedChunkIds": sorted(expected_chunks),
        "citationChunkIds": citations,
        "expectedEvidenceInTop3": bool(expected_chunks.intersection(citations[:3])) if expected_chunks else None,
        "expectedEvidenceInTop5": bool(expected_chunks.intersection(citations[:5])) if expected_chunks else None,
        "errors": errors,
    }


def main():
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("--evidence-report", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    evidence = json.loads(args.evidence_report.read_text(encoding="utf-8"))
    expected = {row["id"]: row for row in evidence["rows"]}
    cases = json.loads(CASES.read_text(encoding="utf-8"))
    if ({case["id"] for case in cases} != expected.keys()
            or any(expected[case["id"]]["question"] != case["question"] for case in cases)):
        parser.error("The evidence report must match the current questions")
    with fixtures() as (_, accounts):
        owner = accounts[0]
        rows = []
        for case in cases:
            run = run_question(owner, case["question"])
            row = score(case, run, set(expected[case["id"]]["expectedChunkIds"]))
            rows.append(row)
            print(case["id"], row["actualOutcome"], row["errors"] or "OK", flush=True)
        assert call("GET", TICKETS, owner)["total"] == 0, "Questions must never submit tickets automatically"
    report = {
        "cases": len(rows),
        "passed": sum(not row["errors"] for row in rows),
        "answerCases": sum(row["expectedOutcome"] == "answered" for row in rows),
        "goldInTop3": sum(row["expectedEvidenceInTop3"] is True for row in rows),
        "goldInTop5": sum(row["expectedEvidenceInTop5"] is True for row in rows),
        "rows": rows,
    }
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print({key: value for key, value in report.items() if key != "rows"})
    raise SystemExit(report["passed"] != len(rows))


if __name__ == "__main__":
    main()
