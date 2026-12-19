"""Exercise inbox isolation, deadlines and assignment on the running local test workbench."""
from concurrent.futures import ThreadPoolExecutor
from threading import Barrier

import requests

from verify_admin import ADMIN
from verify_workbench import BASE, TICKETS, call, fixtures

NOTICES = "/api/support/notifications"


def verify(db, accounts):
    owner, first, second, admin = accounts
    with db.cursor() as cursor:
        cursor.execute("INSERT INTO user_role(user_id,role) VALUES(%s,'ADMIN')", (admin["userId"],))
    assert call("GET", ADMIN + "/assignees", owner, expected=403) is None
    assert call("GET", ADMIN + "/assignees", admin, params={"q": second["username"]}) == [
        {"id": second["userId"], "username": second["username"]},
    ]
    call("GET", NOTICES, expected=401)
    created = call("POST", TICKETS, owner, json={"title": "处理期限复查", "description": "测试改派与通知"})
    ticket_id = created["id"]
    path = TICKETS + f"/{ticket_id}"
    deadline = call("POST", TICKETS, owner, json={"title": "即将到期复查", "description": "测试四小时范围"})
    with db.cursor() as cursor:
        cursor.execute("UPDATE support_ticket_detail SET sla_due_at=NOW()-INTERVAL 1 MINUTE WHERE ticket_id=%s", (ticket_id,))
        cursor.execute("UPDATE support_ticket_detail SET sla_due_at=NOW()+INTERVAL 2 HOUR WHERE ticket_id=%s", (deadline["id"],))
    for state, expected in (("DUE_SOON", deadline["id"]), ("OVERDUE", ticket_id)):
        items = call("GET", TICKETS, owner, params={"sla": state})
        assert items["total"] == 1 and items["items"][0]["id"] == expected and items["items"][0]["slaState"] == state
    call("GET", TICKETS, owner, params={"sla": "unknown"}, expected=400)
    print("Deadline filters: overdue and next four hours use the same page and count criteria.")

    call("POST", path + "/claim", first, json={"version": 0})
    call("POST", path + "/claim", second, expected=409, json={"version": 0})
    owner_page = call("GET", NOTICES, owner, params={"unreadOnly": "true"})
    assert owner_page["total"] == owner_page["unreadCount"] == 1
    notice = owner_page["items"][0]
    assert notice["ticketId"] == ticket_id and notice["eventType"] == "CLAIMED"
    read_path = NOTICES + f"/{notice['id']}/read"
    call("PATCH", read_path, second, expected=404)
    assert call("GET", NOTICES + "/unread-count", owner) == 1
    call("PATCH", read_path, owner)
    call("PATCH", read_path, owner)
    assert call("GET", NOTICES + "/unread-count", owner) == 0
    assert call("GET", NOTICES, owner)["items"][0]["readAt"]
    assert call("GET", NOTICES, second)["total"] == 0
    call("POST", path + "/reply", owner, json={"version": 1, "content": "用户补充信息"})
    assert call("GET", NOTICES, first)["items"][0]["eventType"] == "REPLIED"
    assert call("GET", NOTICES + "/unread-count", owner) == 0
    print("Notifications: one per event, unread filters, durable read and account isolation passed.")

    assign = ADMIN + f"/tickets/{ticket_id}/assignee"
    form = {"version": 2, "assigneeId": second["userId"], "reason": "原客服交班"}
    call("PATCH", assign, first, expected=403, json=form)
    call("PATCH", assign, admin, expected=400, json=form | {"assigneeId": owner["userId"]})
    call("PATCH", assign, admin, expected=400, json=form | {"reason": " "})
    staff_path = ADMIN + f"/accounts/{second['userId']}/state"
    call("PATCH", staff_path, admin, json={"active": False})
    assert call("GET", ADMIN + "/assignees", admin, params={"q": second["username"]}) == []
    call("PATCH", assign, admin, expected=400, json=form)
    call("PATCH", staff_path, admin, json={"active": True})
    second = call("POST", "/auth/login", json={"username": second["username"], "password": second["password"]})
    call("PATCH", assign, admin, expected=409, json=form | {"version": 1})

    gate = Barrier(2)
    def request_assignment():
        gate.wait(timeout=10)
        return requests.patch(BASE + assign, headers={"Authorization": "Bearer " + admin["token"]},
                              json=form, timeout=10).status_code

    with ThreadPoolExecutor(max_workers=2) as pool:
        results = [pool.submit(request_assignment) for _ in range(2)]
        assert sorted(result.result() for result in results) == [200, 409]
    detail = call("GET", path, owner)
    changed = detail["events"][-1]
    assert detail["ticket"]["assignedTo"] == second["userId"] and detail["ticket"]["version"] == 3
    assert changed["actorUserId"] == admin["userId"] and changed["eventType"] == "REASSIGNED"
    assert form["reason"] in changed["content"] and f"#{first['userId']}" in changed["content"]
    assert sum(event["eventType"] == "REASSIGNED" for event in detail["events"]) == 1
    assert call("GET", NOTICES, second)["items"][0]["eventType"] == "REASSIGNED"
    assert call("GET", NOTICES, first)["items"][0]["eventType"] == "REASSIGNED"

    call("POST", path + "/resolve", first, expected=403, json={"version": 3, "content": "之前的客服"})
    call("POST", path + "/resolve", second, json={"version": 3, "content": "已更换部件"})
    assert call("GET", TICKETS, owner, params={"sla": "OVERDUE"})["total"] == 0
    assert call("GET", NOTICES, owner)["items"][0]["eventType"] == "RESOLVED"
    call("POST", path + "/reopen", owner, json={"version": 4, "content": "重新测试仍异常"})
    assert call("GET", TICKETS, owner, params={"sla": "OVERDUE"})["items"][0]["id"] == ticket_id
    assert call("GET", NOTICES, second)["items"][0]["eventType"] == "REOPENED"
    call("PATCH", ADMIN + f"/accounts/{first['userId']}/role", admin, json={"role": "USER"})
    assert call("GET", NOTICES, first)["total"] == 0
    print("Reassignment: admin-only, active staff, concurrent version guard, audit and alerts passed.")
    print("Waiting for requester confirmation excludes the deadline. Returning the ticket resumes the original deadline.")


if __name__ == "__main__":
    with fixtures() as (database, users):
        verify(database, users)
