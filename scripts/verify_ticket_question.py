"""Verify question-to-ticket handoff on the running local workbench."""
from concurrent.futures import ThreadPoolExecutor
import sys
from threading import Barrier
from time import monotonic, sleep

import requests
from redis import Redis
from verify_workbench import BASE, ROOT, TICKETS, call, fixtures

ORIGINS = TICKETS + "/by-question"
QUESTION = "扫地机器人无法自动回充，应该先检查什么？"


def start_question(owner):
    response = requests.post(BASE + "/api/agent/runs", json={"message": QUESTION},
                             headers={"Authorization": "Bearer " + owner["token"]}, timeout=10)
    assert response.status_code == 202, response.status_code
    run_id = response.json()["runId"]
    deadline = monotonic() + 90
    while monotonic() < deadline:
        run = call("GET", "/api/agent/runs/" + run_id, owner)
        if run["status"] == "completed":
            return run
        assert run["status"] in ("queued", "running"), run["status"]
        sleep(1.5)
    raise TimeoutError("Knowledge run did not complete")


def verify(db, accounts):
    owner, staff, _, other = accounts
    run = start_question(owner)
    origin = ORIGINS + "/" + run["runId"]
    preview = call("GET", origin, owner)
    assert preview["link"] is None and preview["question"] == QUESTION
    assert preview["draft"]["description"] and preview["draft"]["title"]
    assert len(preview["references"]) == len(run["citations"])
    assert preview["aiAdvice"]
    assert call("GET", TICKETS, owner)["total"] == 0
    call("GET", origin, staff, expected=404)
    call("GET", origin, other, expected=404)
    print("Preview: verified question ownership, actual citations and no ticket before confirmation.")

    title = "回充失败；清洁后仍报错"
    steps = "清洁触点；重新插拔电源。\n指示灯仍闪烁。"
    payload = {"ticket": preview["draft"] | {"title": title, "productModel": "测试型号"},
               "attemptedSteps": steps, "unresolvedPoints": "仍无法稳定回充",
               "attachReferences": True, "attachAiAdvice": True}
    call("POST", origin, other, expected=404, json=payload)
    gate = Barrier(2)
    def submit():
        gate.wait(timeout=10)
        return call("POST", origin, owner, json=payload)
    with ThreadPoolExecutor(max_workers=2) as pool:
        requests_in_flight = [pool.submit(submit) for _ in range(2)]
        first, second = [request.result() for request in requests_in_flight]
    assert first == second and call("GET", TICKETS, owner)["total"] == 1
    assert call("GET", origin, owner)["link"] == first
    path = TICKETS + "/" + str(first["ticketId"])
    detail = call("GET", path, staff)
    assert detail["ticket"]["title"] == title and detail["ticket"]["productModel"] == "测试型号"
    assert detail["origin"]["question"] == QUESTION and detail["origin"]["attemptedSteps"] == steps
    assert detail["origin"]["references"] == preview["references"]
    assert detail["origin"]["aiAdvice"] == preview["aiAdvice"]
    assert detail["origin"]["unresolvedPoints"] == "仍无法稳定回充"
    assert [event["eventType"] for event in detail["events"]] == ["CREATED"]
    call("GET", path, other, expected=404)
    assert call("GET", ORIGINS, other) == []
    print("Concurrent confirmation: one ticket and one CREATED event, with the confirmed fields intact.")

    call("POST", path + "/claim", staff, json={"version": 0})
    call("POST", path + "/reply", staff, json={"version": 1, "content": "请检查充电座指示灯"})
    assert call("GET", ORIGINS, owner)[0]["status"] == "IN_PROGRESS"
    call("POST", path + "/resolve", staff, json={"version": 2, "content": "已完成处理"})
    call("POST", path + "/close", owner, json={"version": 3})
    login = call("POST", "/auth/login", json={"username": owner["username"], "password": owner["password"]})
    assert call("GET", origin, login)["link"]["status"] == "CLOSED"
    assert call("POST", origin, login, json=payload)["ticketId"] == first["ticketId"]
    with db.cursor() as cursor:
        cursor.execute("SELECT COUNT(*) FROM support_ticket_question_origin WHERE run_id=%s", (run["runId"],))
        assert cursor.fetchone() == (1,)
    assert_saved_when_run_expires(run, login, detail["origin"])
    print("Follow-up: claim, reply, close and link recovery after a fresh login passed.")


def assert_saved_when_run_expires(run, owner, expected):
    if str(ROOT) not in sys.path:
        sys.path.insert(0, str(ROOT))
    from ragagent.persistence.run_store import RedisRunStore

    run_id = run["runId"]
    with Redis(host="127.0.0.1", port=6379) as redis:
        assert redis.delete(RedisRunStore._key(run_id)) == 1, "Expected only the just-created test run"
    response = requests.get(BASE + "/api/agent/runs/" + run_id,
                            headers={"Authorization": "Bearer " + owner["token"]}, timeout=10)
    assert response.status_code == 404
    assert call("GET", ORIGINS + "/" + run_id, owner)["snapshot"] == expected
    print("Expired run: confirmed AI advice, user steps and references are still available.")


if __name__ == "__main__":
    with fixtures() as (database, users):
        verify(database, users)
