"""Verify admin commands against the running local test project."""
import secrets
import uuid

from redis import Redis
from verify_workbench import TICKETS, call, fixtures

ADMIN = "/api/support/admin"


def verify(db, accounts):
    owner, manager, agent, _ = accounts
    with db.cursor() as cursor:
        cursor.execute("UPDATE user_role SET role='ADMIN' WHERE user_id=%s", (manager["userId"],))
    call("GET", ADMIN + "/overview", expected=401)
    call("GET", ADMIN + "/accounts", owner, expected=403)
    call("GET", ADMIN + "/overview", agent, expected=403)
    call("POST", ADMIN + "/tickets", owner, expected=403, json={
        "userId": owner["userId"], "ticket": {"title": "fixture", "description": "fixture"}})
    overview = call("GET", ADMIN + "/overview", manager)
    assert overview["activeAccounts"] >= len(accounts)
    call("PATCH", ADMIN + f"/accounts/{manager['userId']}/state", manager, expected=403, json={"active": False})
    print("Admin permissions: anonymous, user, staff and protected admin accounts passed.")

    credentials = {"username": "wbadmin_" + uuid.uuid4().hex, "password": secrets.token_urlsafe(22)}
    new_account = credentials | {"email": "workbench@example.invalid", "role": "USER"}
    try:
        call("POST", ADMIN + "/accounts", manager, expected=400, json=new_account | {"role": "ADMIN"})
        created = call("POST", ADMIN + "/accounts", manager, json=new_account)
        account_path = ADMIN + f"/accounts/{created['id']}"
        page = call("GET", ADMIN + "/accounts", manager, params={"q": credentials["username"], "active": "true"})
        assert page == {"total": 1, "items": [created]} and "password" not in created
        first_login = call("POST", "/auth/login", json=credentials)
        changed = call("PATCH", account_path + "/role", manager, json={"role": "SUPPORT_AGENT"})
        assert changed["role"] == "SUPPORT_AGENT"
        assert call("GET", "/api/support/me", first_login)["role"] == "SUPPORT_AGENT"
        disabled = call("PATCH", account_path + "/state", manager, json={"active": False})
        assert disabled["disabledAt"]
        call("GET", "/api/support/me", first_login, expected=401)
        call("POST", "/auth/login", expected=401, json=credentials)
        disabled_page = call("GET", ADMIN + "/accounts", manager, params={"q": credentials["username"], "active": "false"})
        assert disabled_page["total"] == 1
        call("PATCH", account_path + "/state", manager, json={"active": True})
        call("GET", "/api/support/me", first_login, expected=401)
        second_login = call("POST", "/auth/login", json=credentials)
        assert first_login["token"] != second_login["token"]
        assert call("GET", "/api/support/me", second_login)["role"] == "SUPPORT_AGENT"
        print("Accounts: create, search, role edit, disable, session revocation and restore passed.")

        ticket = call("POST", ADMIN + "/tickets", manager, json={
            "userId": created["id"], "ticket": {"title": "后台代建验收", "description": "本机测试"}})
        assert ticket["userId"] == created["id"] and ticket["version"] == 0
        detail = TICKETS + f"/{ticket['id']}"
        deletion = ADMIN + f"/tickets/{ticket['id']}"
        assert call("GET", detail, second_login)["events"][0]["actorUserId"] == manager["userId"]
        call("DELETE", deletion, agent, expected=403, json={"version": 0})
        call("DELETE", deletion, manager, expected=409, json={"version": 0})
        call("POST", detail + "/claim", agent, json={"version": 0})
        call("PATCH", ADMIN + f"/accounts/{agent['userId']}/state", manager, expected=409, json={"active": False})
        call("PATCH", ADMIN + f"/accounts/{agent['userId']}/role", manager, expected=409, json={"role": "USER"})
        call("POST", detail + "/resolve", agent, json={"version": 1, "content": "验收处理结果"})
        call("POST", detail + "/close", second_login, json={"version": 2})
        call("DELETE", deletion, manager, expected=409, json={"version": 2})
        call("DELETE", deletion, manager, json={"version": 3})
        call("GET", detail, second_login, expected=404)
        assert call("GET", TICKETS, second_login)["total"] == 0
        with db.cursor() as cursor:
            cursor.execute("SELECT deleted_by, deleted_at FROM support_ticket WHERE id=%s", (ticket["id"],))
            deleted_by, deleted_at = cursor.fetchone()
            assert deleted_by == manager["userId"] and deleted_at
            cursor.execute("SELECT event_type FROM support_ticket_event WHERE ticket_id=%s ORDER BY id", (ticket["id"],))
            assert [r[0] for r in cursor.fetchall()] == ["CREATED", "CLAIMED", "RESOLVED", "CLOSED", "DELETED"]
        print("Tickets: create on behalf, unfinished work safeguards, stale deletion and preserved history passed.")
    finally:
        with db.cursor() as cursor, Redis(host="127.0.0.1", port=6379) as redis:
            cursor.execute("SELECT id FROM `user` WHERE username=%s", (credentials["username"],))
            row = cursor.fetchone()
            if row:
                cursor.execute("DELETE FROM support_ticket WHERE user_id=%s", row)
                cursor.execute("DELETE FROM `user` WHERE id=%s AND username=%s", (row[0], credentials["username"]))
                redis.delete("login:" + str(row[0]))


if __name__ == "__main__":
    with fixtures() as (database, users):
        verify(database, users)
