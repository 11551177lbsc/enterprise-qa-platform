"""Verify that the running workbench closes only the ticket version the user approved."""
from time import monotonic, sleep

import requests

from verify_workbench import BASE, TICKETS, call, fixtures


def wait_run(path, user, status):
    deadline = monotonic() + 60
    while monotonic() < deadline:
        run = call("GET", path, user)
        if run["status"] == status:
            return run
        assert run["status"] in ("queued", "running"), (run["status"], run.get("error"))
        sleep(0.5)
    raise TimeoutError("Agent did not reach " + status)


def start_close(ticket_id, user):
    response = requests.post(BASE + "/api/agent/runs",
                             json={"message": f"关闭工单 {ticket_id}"},
                             headers={"Authorization": "Bearer " + user["token"]}, timeout=10)
    assert response.status_code == 202
    path = "/api/agent/runs/" + response.json()["runId"]
    pending = wait_run(path, user, "waiting_approval")["pendingApproval"]
    assert pending["toolName"] == "update_support_ticket"
    assert pending["arguments"]["status"] == "CLOSED"
    return path, pending


def verify(users):
    owner, staff = users[:2]
    ticket = call("POST", TICKETS, owner, json={"title": "审批版本验收", "description": "本机追踪用例"})
    detail = TICKETS + "/" + str(ticket["id"])
    call("POST", detail + "/claim", staff, json={"version": 0})
    call("POST", detail + "/resolve", staff, json={"version": 1, "content": "第一次处理建议"})
    path, pending = start_close(ticket["id"], owner)
    assert pending["arguments"]["version"] == 2 and pending["ticketPreview"]["resolution"] == "第一次处理建议"

    call("POST", detail + "/reopen", owner, json={"version": 2, "content": "仍未解决"})
    call("POST", detail + "/resolve", staff, json={"version": 3, "content": "已换新并测试通过"})
    approval = path + "/approvals/" + pending["approvalId"]
    response = requests.post(BASE + approval, json={"approved": True},
                             headers={"Authorization": "Bearer " + owner["token"]}, timeout=10)
    assert response.status_code == 409
    snapshot = call("GET", detail, owner)
    assert snapshot["ticket"]["status"] == "RESOLVED" and snapshot["ticket"]["version"] == 4
    assert not any(event["eventType"] == "CLOSED" for event in snapshot["events"])

    path, pending = start_close(ticket["id"], owner)
    assert pending["arguments"]["version"] == 4 and pending["ticketPreview"]["resolution"] == "已换新并测试通过"
    call("POST", path + "/approvals/" + pending["approvalId"], owner, json={"approved": True})
    wait_run(path, owner, "completed")
    snapshot = call("GET", detail, owner)
    assert snapshot["ticket"]["status"] == "CLOSED" and snapshot["ticket"]["version"] == 5
    assert sum(event["eventType"] == "CLOSED" for event in snapshot["events"]) == 1
    print("Agent approval: stale version returned 409; fresh result closed exactly once.")


if __name__ == "__main__":
    with fixtures() as (_, users):
        verify(users)
