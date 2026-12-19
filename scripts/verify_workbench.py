"""Exercise the running local workbench against ailll_agent_test with disposable accounts."""
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from datetime import datetime, timedelta
from pathlib import Path
import secrets
import threading
import uuid

from dotenv import dotenv_values
import pymysql
import requests
from redis import Redis

ROOT = Path(__file__).resolve().parents[1]
BASE = "http://127.0.0.1:8080"
TICKETS = "/api/support/tickets"


def call(method, path, account=None, expected=200, **kwargs):
    headers = kwargs.pop("headers", {}).copy()
    if account:
        headers["Authorization"] = "Bearer " + account["token"]
    response = requests.request(method, BASE + path, headers=headers, timeout=10, **kwargs)
    assert response.status_code == expected, (method, path, expected, response.status_code, response.text[:200])
    if expected >= 400 and "json" in response.headers.get("Content-Type", ""):
        assert response.json()["code"] == expected, (method, path, "inconsistent error response")
    if expected == 200 and "json" in response.headers.get("Content-Type", ""):
        body = response.json()
        return body.get("data", body)


@contextmanager
def fixtures():
    config = dotenv_values(ROOT / ".env", encoding="utf-8-sig", interpolate=False)
    if config.get("MYSQL_DATABASE") != "ailll_agent_test":
        raise RuntimeError("This check uses only the local ailll_agent_test database.")
    db = pymysql.connect(host="127.0.0.1", user=config["MYSQL_USERNAME"], password=config["MYSQL_PASSWORD"],
                         database="ailll_agent_test", charset="utf8mb4", autocommit=True)
    names = []
    accounts = []
    try:
        with db.cursor() as cursor:
            for role in ("USER", "SUPPORT_AGENT", "SUPPORT_AGENT", "USER"):
                name = "wbcheck_" + uuid.uuid4().hex
                credentials = {"username": name, "password": secrets.token_urlsafe(22)}
                call("POST", "/auth/register", json=credentials)
                names.append(name)
                account = call("POST", "/auth/login", json=credentials)
                cursor.execute("SELECT id FROM `user` WHERE username=%s", (name,))
                assert cursor.fetchone() == (account["userId"],), "Java is using a different database"
                profile = call("GET", "/api/support/me", account)
                assert (profile["role"], profile["username"], profile["userId"]) == ("USER", name, account["userId"])
                if role == "SUPPORT_AGENT":
                    cursor.execute("INSERT INTO user_role(user_id,role) VALUES(%s,%s)", (account["userId"], role))
                accounts.append(account | credentials)
        yield db, accounts
    finally:
        # Remove only rows belonging to the UUID-named accounts made by this invocation.
        with db.cursor() as cursor, Redis(host="127.0.0.1", port=6379) as redis:
            for name in names:
                cursor.execute("SELECT id FROM `user` WHERE username=%s", (name,))
                row = cursor.fetchone()
                if row:
                    cursor.execute("DELETE FROM agent_tool_execution WHERE user_id=%s", row)
                    cursor.execute("DELETE FROM support_ticket WHERE user_id=%s", row)
                    cursor.execute("DELETE FROM `user` WHERE id=%s AND username=%s", (row[0], name))
                    redis.delete("login:" + str(row[0]))
        db.close()


def verify(db, accounts):
    owner, first, second, other = accounts
    call("POST", "/auth/register", expected=409, json={"username": owner["username"], "password": owner["password"]})
    call("GET", TICKETS, expected=401)
    call("GET", TICKETS + "?queue=true", owner, expected=403)
    call("POST", TICKETS, owner, expected=400, json={"title": " ", "description": "test"})
    ticket = call("POST", TICKETS, owner, json={"title": "回充失败", "description": "手动归位仍报错"})
    path = TICKETS + "/" + str(ticket["id"])
    call("GET", path, other, expected=404)
    call("POST", path + "/claim", owner, expected=403, json={"version": 0})
    gate = threading.Barrier(2)

    def claim(agent):
        seen = call("GET", path, agent)["ticket"]["version"]
        gate.wait(timeout=10)
        response = requests.post(BASE + path + "/claim", json={"version": seen},
                                 headers={"Authorization": "Bearer " + agent["token"]}, timeout=10)
        return response.status_code, agent

    with ThreadPoolExecutor(max_workers=2) as pool:
        results = list(pool.map(claim, (first, second)))
    assert sorted(code for code, _ in results) == [200, 409], [code for code, _ in results]
    handler = next(agent for code, agent in results if code == 200)
    detail = call("GET", path, owner)
    assert detail["ticket"]["assignedTo"] == handler["userId"]
    assert [e["eventType"] for e in detail["events"]] == ["CREATED", "CLAIMED"]
    assert detail["events"][-1]["actorUserId"] == handler["userId"]
    print("Concurrent claims: one HTTP 200, one HTTP 409, one CLAIMED event.")

    def act(who, action, version, note=None, expected=200):
        return call("POST", path + "/" + action, who, expected, json={"version": version, "content": note})

    act(owner, "reply", 1, "已清洁触点")
    act(handler, "resolve", 1, "旧页面回复", 409)
    act(handler, "resolve", 2, "请重新配对充电座")
    act(owner, "reopen", 3, "重新配对后问题仍存在")
    act(handler, "resolve", 4, "已更换底座")
    act(owner, "close", 5)
    act(owner, "close", 5, expected=409)
    detail = call("GET", path, owner)
    assert detail["ticket"]["status"] == "CLOSED" and detail["ticket"]["version"] == 6
    assert [e["eventType"] for e in detail["events"]] == [
        "CREATED", "CLAIMED", "REPLIED", "RESOLVED", "REOPENED", "RESOLVED", "CLOSED"]
    print("Owner isolation, stale edit, reopen and confirmed closure passed.")

    with db.cursor() as cursor:
        cursor.executemany("INSERT INTO support_ticket(user_id,title,description,updated_at) "
                           "VALUES(%s,%s,'fixture','2020-01-01')",
                           [(owner["userId"], f"page-{n}") for n in range(101)])
    def page(n):
        return call("GET", TICKETS + f"?status=OPEN&size=100&page={n}", owner)
    first_page, last_page = page(1), page(2)
    ids = [item["id"] for item in first_page["items"] + last_page["items"]]
    assert first_page["total"] == 101 and len(first_page["items"]) == 100 and len(last_page["items"]) == 1
    assert ids == sorted(set(ids), reverse=True)
    assert page(3)["items"] == []
    print("101 same-timestamp tickets: stable order, last page and empty page passed.")


def verify_priority(db, accounts):
    owner, agent, other_agent, _ = accounts
    created = call("POST", TICKETS, owner, json={"title": "升级验收", "description": "回充失败"})
    path = TICKETS + "/" + str(created["id"])
    call("POST", path + "/claim", agent, json={"version": 0})
    upgrade = {"version": 1, "priority": "URGENT"}
    call("POST", path + "/priority", owner, expected=403, json=upgrade)
    call("POST", path + "/priority", other_agent, expected=403, json=upgrade)
    before = datetime.now().replace(microsecond=0) + timedelta(hours=4)
    changed = call("POST", path + "/priority", agent, json=upgrade)
    deadline = datetime.fromisoformat(changed["slaDueAt"])
    assert before <= deadline <= datetime.now() + timedelta(hours=4)
    assert changed["priority"] == "URGENT" and deadline < datetime.fromisoformat(created["slaDueAt"])
    call("POST", path + "/priority", agent, expected=409, json=upgrade)
    lowered = call("POST", path + "/priority", agent, json={"version": 2, "priority": "MEDIUM"})
    assert lowered["slaDueAt"] == changed["slaDueAt"]
    with db.cursor() as cursor:
        earlier = before - timedelta(hours=3)
        cursor.execute("UPDATE support_ticket_detail SET sla_due_at=%s WHERE ticket_id=%s", (earlier, created["id"]))
    config = dotenv_values(ROOT / ".env", encoding="utf-8-sig", interpolate=False)
    headers = {"X-Agent-Invocation-Id": str(uuid.uuid4()), "X-Agent-Service-Token": config["AGENT_SERVICE_TOKEN"]}
    agent_path = "/internal/agent-tools/tickets/" + str(created["id"])
    call("POST", agent_path + "/update-preview", owner, expected=403, headers=headers, json={"priority": "URGENT"})
    call("PATCH", agent_path, owner, expected=403,
         headers=headers | {"X-Agent-Invocation-Id": str(uuid.uuid4())}, json={"priority": "URGENT", "version": 3})
    call("PATCH", agent_path, agent, expected=409, headers=headers, json={"priority": "URGENT"})
    preview = call("POST", agent_path + "/update-preview", agent, headers=headers, json={"priority": "URGENT"})
    assert preview["version"] == 3
    approved = {"priority": "URGENT", "version": preview["version"]}
    call("PATCH", agent_path, agent, expected=409, headers=headers, json=approved)
    approved_headers = headers | {"X-Agent-Invocation-Id": str(uuid.uuid4())}
    for _ in range(2):  # The second confirmation replays the same outcome.
        saved = call("PATCH", agent_path, agent, headers=approved_headers, json=approved)
        assert datetime.fromisoformat(saved["slaDueAt"]) == earlier
    detail = call("GET", path, owner)
    changes = [e for e in detail["events"] if e["eventType"] == "PRIORITY_CHANGED"]
    assert len(changes) == 3 and detail["ticket"]["version"] == 4
    assert [e["actorUserId"] for e in changes] == [agent["userId"]] * 3
    print("SLA, stale version, Agent request conflict and replay passed.")


if __name__ == "__main__":
    with fixtures() as (database, users):
        verify(database, users)
        verify_priority(database, users)
