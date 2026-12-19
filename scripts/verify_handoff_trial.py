"""Compare staff follow-up on paired manual and assisted tickets in the local test database."""
from argparse import ArgumentParser
import json
from pathlib import Path

from verify_agent_resolution import CASES, run_question
from verify_ticket_question import ORIGINS
from verify_workbench import ROOT, TICKETS, call, fixtures

PILOT_CASES = ROOT / "ragagent/evals/handoff_cases.json"


def follow_up(staff, ticket_id, checklist):
    path = TICKETS + "/" + str(ticket_id)
    detail = call("GET", path, staff)
    ticket, origin = detail["ticket"], detail.get("origin") or {}
    # Only confirmed facts count. AI suggestions and evidence can inform a reply but cannot establish prior actions.
    confirmed = "\n".join(filter(None, (
        ticket["description"], origin.get("attemptedSteps"), origin.get("unresolvedPoints"),
    )))
    questions = [
        check["question"] for check in checklist
        if not (ticket.get(check["field"]) if "field" in check else check["value"] in confirmed)
    ]
    if questions:
        claimed = call("POST", path + "/claim", staff, json={"version": ticket["version"]})
        content = "\n".join(questions)
        call("POST", path + "/reply", staff, json={"version": claimed["version"], "content": content})
    events = call("GET", path, staff)["events"]
    replies = [event for event in events if event["eventType"] == "REPLIED"]
    assert len(replies) == int(bool(questions))
    if replies:
        assert replies[0]["content"] == content
    return {"questions": questions, "replyEvents": len(replies)}


def verify(owner, staff):
    questions = {case["id"]: case["question"] for case in json.loads(CASES.read_text(encoding="utf-8"))}
    cases = json.loads(PILOT_CASES.read_text(encoding="utf-8"))
    rows = []
    for index, case in enumerate(cases):
        case_id = case["id"]
        run = run_question(owner, questions[case_id])
        if run["status"] != "completed":
            raise AssertionError((case_id, run["status"]))
        path = ORIGINS + "/" + run["runId"]
        preview = call("GET", path, owner)
        form = preview["draft"] | {
            "title": case["title"], "description": case["description"], "productModel": case.get("model"),
        }
        manual_form = form | {
            "description": "\n".join(filter(None, (case["description"], case.get("manualDetails")))),
        }
        handoff = {
            "ticket": form,
            "attemptedSteps": case.get("attemptedSteps"),
            "unresolvedPoints": case.get("unresolvedPoints"),
            "attachAiAdvice": True,
            "attachReferences": True,
        }
        variants = [
            ("manual", lambda: call("POST", TICKETS, owner, json=manual_form)["id"]),
            ("assisted", lambda: call("POST", path, owner, json=handoff)["ticketId"]),
        ]
        if index % 2:
            variants.reverse()
        outcomes = {}
        for name, create in variants:
            outcomes[name] = follow_up(staff, create(), case["checks"])
        rows.append({"id": case_id, **outcomes})
        print(case_id, len(outcomes["manual"]["questions"]), len(outcomes["assisted"]["questions"]), flush=True)
    assert call("GET", TICKETS, owner)["total"] == len(cases) * 2
    return {
        "cases": len(rows),
        "followUpQuestions": {name: sum(len(row[name]["questions"]) for row in rows)
                              for name in ("manual", "assisted")},
        "ticketsWithStaffReply": {name: sum(row[name]["replyEvents"] for row in rows)
                                  for name in ("manual", "assisted")},
        "rows": rows,
    }


if __name__ == "__main__":
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    with fixtures() as (_, accounts):
        report = verify(*accounts[:2])
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print({key: value for key, value in report.items() if key != "rows"})
