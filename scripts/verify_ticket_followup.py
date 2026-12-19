"""Exercise ticket scope filters and idempotent submissions against the local test database."""
from concurrent.futures import ThreadPoolExecutor
from threading import Barrier
from uuid import uuid4

from verify_workbench import TICKETS, call, fixtures


def concurrent_create(path, actor, payload, headers):
    gate = Barrier(2)

    def submit():
        gate.wait(timeout=10)
        return call("POST", path, actor, headers=headers, json=payload)

    with ThreadPoolExecutor(max_workers=2) as pool:
        jobs = [pool.submit(submit) for _ in range(2)]
        results = [job.result() for job in jobs]
    assert results[0]["id"] == results[1]["id"]
    return results[0]


def verify(db, users):
    owner, staff, admin, other = users
    with db.cursor() as cursor:
        cursor.execute("UPDATE user_role SET role='ADMIN' WHERE user_id=%s", (admin["userId"],))

    payload = {"title": "提交验收", "description": "隔离测试"}
    headers = {"Idempotency-Key": str(uuid4())}
    ticket = concurrent_create(TICKETS, owner, payload, headers)
    call("POST", TICKETS, owner, expected=409, headers=headers, json=payload | {"description": "修改内容"})
    replay = call("POST", TICKETS, owner, headers=headers, json=payload)
    assert replay["id"] == ticket["id"]
    assert call("GET", TICKETS, owner)["total"] == 1
    separate = call("POST", TICKETS, owner, headers={"Idempotency-Key": str(uuid4())}, json=payload)
    assert separate["id"] != ticket["id"]

    delegated_path = "/api/support/admin/tickets"
    delegated_body = {"userId": other["userId"], "ticket": payload}
    delegated = concurrent_create(delegated_path, admin, delegated_body, headers)
    call("POST", delegated_path, admin, expected=409, headers=headers,
         json=delegated_body | {"userId": owner["userId"]})
    delegated_again = call("POST", delegated_path, admin, headers=headers, json=delegated_body)
    assert delegated["id"] == delegated_again["id"]
    assert call("GET", TICKETS + f"/{delegated['id']}", other)["events"][0]["actorUserId"] == admin["userId"]
    for saved, actor in [(ticket, owner), (delegated, other)]:
        assert [row["eventType"] for row in call("GET", TICKETS + f"/{saved['id']}", actor)["events"]] == ["CREATED"]
    print("Idempotency: concurrent manual and delegated submissions, replay and different payload conflict passed.")

    def queue(user, scope):
        return {item["id"] for item in call("GET", TICKETS, user, params={"scope": scope, "size": 100})["items"]}

    call("GET", TICKETS + "?scope=assigned", owner, expected=403)
    assert ticket["id"] in queue(staff, "unassigned")
    call("POST", TICKETS + f"/{ticket['id']}/claim", staff, json={"version": 0})
    assert ticket["id"] in queue(staff, "assigned") and ticket["id"] not in queue(staff, "unassigned")
    assert ticket["id"] not in queue(admin, "assigned")
    print("Queue scopes: not assigned, self-assigned and ordinary-user restrictions passed.")


if __name__ == "__main__":
    with fixtures() as (database, accounts):
        verify(database, accounts)
