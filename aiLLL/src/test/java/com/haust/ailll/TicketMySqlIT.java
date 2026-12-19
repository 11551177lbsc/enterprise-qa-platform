package com.haust.ailll;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.haust.ailll.client.AgentRunClient;
import com.haust.ailll.dto.agenttool.CreateTicketRequest;
import com.haust.ailll.dto.agenttool.UpdateTicketRequest;
import com.haust.ailll.mapper.AgentToolExecutionMapper;
import com.haust.ailll.mapper.SupportWorkflowMapper;
import com.haust.ailll.mapper.TicketNotificationMapper;
import com.haust.ailll.service.AgentToolService;
import com.haust.ailll.service.TicketService;
import com.haust.ailll.service.TicketQuestionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "WORKBENCH_MYSQL_TEST", matches = "true")
class TicketMySqlIT {
    @Autowired TicketService tickets;
    @Autowired TicketQuestionService questions;
    @Autowired AgentToolService tools;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @MockitoSpyBean SupportWorkflowMapper workflow;
    @MockitoSpyBean AgentToolExecutionMapper executions;
    @MockitoSpyBean TicketNotificationMapper notices;
    @MockitoBean AgentRunClient agent;

    @Test void transferredTicketKeepsItsSourceAndOnlyCreatesOneTicket() {
        assertEquals("ailll_agent_test", db.queryForObject("SELECT DATABASE()", String.class));
        String name = "wbcheck_" + UUID.randomUUID();
        db.update("INSERT INTO `user`(username,password) VALUES(?,?)", name, "unused-test-account");
        long actor = db.queryForObject("SELECT id FROM `user` WHERE username=?", Long.class, name);
        var runId = UUID.randomUUID();
        String agentJson = """
                {"runId":"%s","userId":%s,"status":"completed","input":"原始问题","answer":"建议查看指示灯",
                 "resolution":{"outcome":"answered","ticketDraft":null},
                 "citations":[{"chunkId":"1","source":"设备手册","excerpt":"检查指示灯"}]}
                """.formatted(runId, actor);
        when(agent.read("Bearer fixture", runId)).thenReturn(ResponseEntity.ok(agentJson.getBytes(StandardCharsets.UTF_8)));
        try {
            var draft = questions.preview(actor, runId, "Bearer fixture");
            assertEquals("原始问题", draft.draft().title());
            var form = new CreateTicketRequest("回充失败；重启后仍报错", "已确认的描述", "MEDIUM");
            var first = questions.submit(actor, runId, "Bearer fixture", form,
                    new TicketQuestionService.Handoff("已清洁触点", "仍然无法回充", true, true));
            var second = questions.submit(actor, runId, "Bearer fixture", form,
                    new TicketQuestionService.Handoff("另一份草稿", null, false, false));
            assertEquals(first, second);
            var detail = questions.detail(actor, first.ticketId());
            assertEquals(form.title(), detail.ticket().getTitle());
            assertEquals("已清洁触点", detail.origin().attemptedSteps());
            assertEquals("仍然无法回充", detail.origin().unresolvedPoints());
            assertEquals("建议查看指示灯", detail.origin().aiAdvice());
            assertEquals(draft.references(), detail.origin().references());
            when(agent.read("Bearer fixture", runId)).thenReturn(ResponseEntity.notFound().build());
            assertEquals(detail.origin(), questions.preview(actor, runId, "Bearer fixture").snapshot());
            assertEquals(1, detail.events().size());
            var privateRun = UUID.randomUUID();
            when(agent.read("Bearer fixture", privateRun)).thenReturn(ResponseEntity.ok(
                    agentJson.replace(runId.toString(), privateRun.toString()).getBytes(StandardCharsets.UTF_8)));
            var privateLink = questions.submit(actor, privateRun, "Bearer fixture", form,
                    new TicketQuestionService.Handoff(null, null, false, false));
            var privateSnapshot = questions.detail(actor, privateLink.ticketId()).origin();
            assertNull(privateSnapshot.aiAdvice());
            assertTrue(privateSnapshot.references().isEmpty());
            assertEquals(2, tickets.list(actor, false, null, 1, 20).total());
        } finally {
            db.update("DELETE FROM support_ticket WHERE user_id=?", actor);
            db.update("DELETE FROM `user` WHERE id=? AND username=?", actor, name);
        }
    }

    @Test void eventFailureRollsBackStatusVersionAndAssignmentTogether() {
        assertEquals("ailll_agent_test", db.queryForObject("SELECT DATABASE()", String.class));
        String name = "wbcheck_" + UUID.randomUUID();
        db.update("INSERT INTO `user`(username,password) VALUES(?,?)", name, "unused-test-account");
        long actor = db.queryForObject("SELECT id FROM `user` WHERE username=?", Long.class, name);
        try {
            db.update("INSERT INTO user_role(user_id,role) VALUES(?,'SUPPORT_AGENT')", actor);
            long id = tickets.create(actor, new CreateTicketRequest("事务验收", "模拟写历史失败", null)).getId();
            doThrow(new IllegalStateException("simulated event write failure")).when(workflow)
                    .insertTicketEvent(eq(id), eq(actor), eq("CLAIMED"), anyString(), anyString(), anyString());
            assertThrows(IllegalStateException.class, () -> tickets.act(actor, id, "claim", 0, null));
            var saved = tickets.detail(actor, id);
            assertEquals("OPEN", saved.ticket().getStatus());
            assertEquals(0, saved.ticket().getVersion());
            assertNull(saved.ticket().getAssignedTo());
            assertEquals(1, saved.events().size());
            assertEquals("CREATED", saved.events().get(0).getEventType());
        } finally {
            db.update("DELETE FROM support_ticket WHERE user_id=?", actor);
            db.update("DELETE FROM `user` WHERE id=? AND username=?", actor, name);
        }
    }

    @Test void failedNotificationWriteRollsBackTheEventAndTheClaim() {
        assertEquals("ailll_agent_test", db.queryForObject("SELECT DATABASE()", String.class));
        String name = "wbcheck_" + UUID.randomUUID();
        String staffName = "wbcheck_" + UUID.randomUUID();
        db.update("INSERT INTO `user`(username,password) VALUES(?,?),(?,?)",
                name, "unused-test-account", staffName, "unused-test-account");
        long owner = db.queryForObject("SELECT id FROM `user` WHERE username=?", Long.class, name);
        long staff = db.queryForObject("SELECT id FROM `user` WHERE username=?", Long.class, staffName);
        try {
            db.update("INSERT INTO user_role(user_id,role) VALUES(?,'SUPPORT_AGENT')", staff);
            long id = tickets.create(owner, new CreateTicketRequest("通知事务验收", "模拟写通知失败", null)).getId();
            doThrow(new IllegalStateException("simulated notification write failure")).when(notices)
                    .publish(anyLong(), eq(owner));
            assertThrows(IllegalStateException.class, () -> tickets.act(staff, id, "claim", 0, null));
            var saved = tickets.detail(owner, id);
            assertEquals("OPEN", saved.ticket().getStatus());
            assertEquals(0, saved.ticket().getVersion());
            assertNull(saved.ticket().getAssignedTo());
            assertEquals(1, saved.events().size());
            assertEquals("CREATED", saved.events().get(0).getEventType());
            assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM support_ticket_notification WHERE recipient_user_id=?",
                    Integer.class, owner));
        } finally {
            db.update("DELETE FROM support_ticket WHERE user_id=?", owner);
            db.update("DELETE FROM `user` WHERE username IN (?,?)", name, staffName);
        }
    }

    @Test void interruptedAgentWriteRollsBackAndConcurrentRetriesReplayTheSameTicket() throws Exception {
        assertEquals("ailll_agent_test", db.queryForObject("SELECT DATABASE()", String.class));
        String name = "wbcheck_" + UUID.randomUUID();
        db.update("INSERT INTO `user`(username,password) VALUES(?,?)", name, "unused-test-account");
        long actor = db.queryForObject("SELECT id FROM `user` WHERE username=?", Long.class, name);
        String invocationId = UUID.randomUUID().toString();
        var form = new CreateTicketRequest("Agent 恢复验收", "模拟写入完成结果前中断", "HIGH");
        var pool = Executors.newFixedThreadPool(2);
        try {
            doThrow(new IllegalStateException("simulated interruption before commit")).when(executions)
                    .complete(eq(invocationId), anyString());
            assertThrows(IllegalStateException.class, () -> tools.createTicket(actor, form, invocationId));
            reset(executions);

            assertEquals("PROCESSING", db.queryForObject(
                    "SELECT status FROM agent_tool_execution WHERE invocation_id=?", String.class, invocationId));
            assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM support_ticket WHERE user_id=?", Integer.class, actor));
            var different = new CreateTicketRequest(form.title(), "不同的描述", form.priority());
            assertEquals(409, assertThrows(ResponseStatusException.class,
                    () -> tools.createTicket(actor, different, invocationId)).getStatusCode().value());
            assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM support_ticket WHERE user_id=?", Integer.class, actor));

            var first = pool.submit(() -> tools.createTicket(actor, form, invocationId));
            var second = pool.submit(() -> tools.createTicket(actor, form, invocationId));
            var result = json.readTree(json.writeValueAsBytes(first.get(15, TimeUnit.SECONDS)));
            assertEquals(result, json.readTree(json.writeValueAsBytes(second.get(15, TimeUnit.SECONDS))));
            assertEquals(result, json.readTree(json.writeValueAsBytes(tools.createTicket(actor, form, invocationId))));
            assertEquals(409, assertThrows(ResponseStatusException.class,
                    () -> tools.createTicket(actor + 1, form, invocationId)).getStatusCode().value());
            assertEquals(409, assertThrows(ResponseStatusException.class,
                    () -> tools.listTickets(actor, invocationId)).getStatusCode().value());
            assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM support_ticket WHERE user_id=?", Integer.class, actor));
            assertEquals(1, db.queryForObject("""
                    SELECT COUNT(*) FROM support_ticket_event WHERE ticket_id=? AND event_type='CREATED'
                    """, Integer.class, result.get("id").asLong()));
            assertEquals("SUCCEEDED", db.queryForObject(
                    "SELECT status FROM agent_tool_execution WHERE invocation_id=?", String.class, invocationId));
        } finally {
            pool.shutdownNow();
            db.update("DELETE FROM agent_tool_execution WHERE user_id=?", actor);
            db.update("DELETE FROM support_ticket WHERE user_id=?", actor);
            db.update("DELETE FROM `user` WHERE id=? AND username=?", actor, name);
        }
    }

    @Test void agentReplaysBusinessRejectionAndProtectsLegacyInvocations() {
        assertEquals("ailll_agent_test", db.queryForObject("SELECT DATABASE()", String.class));
        String name = "wbcheck_" + UUID.randomUUID();
        db.update("INSERT INTO `user`(username,password) VALUES(?,?)", name, "unused-test-account");
        long actor = db.queryForObject("SELECT id FROM `user` WHERE username=?", Long.class, name);
        String invocationId = UUID.randomUUID().toString();
        String legacyId = UUID.randomUUID().toString();
        try {
            var ticket = tickets.create(actor, new CreateTicketRequest("Agent 审计验收", "待客服接单", null));
            var close = new UpdateTicketRequest(null, null, null, "CLOSED", ticket.getVersion());
            var rejection = assertThrows(ResponseStatusException.class,
                    () -> tools.updateTicket(actor, ticket.getId(), close, invocationId));
            assertEquals(409, rejection.getStatusCode().value());
            assertEquals("FAILED", db.queryForObject(
                    "SELECT status FROM agent_tool_execution WHERE invocation_id=?", String.class, invocationId));
            var replay = assertThrows(ResponseStatusException.class,
                    () -> tools.updateTicket(actor, ticket.getId(), close, invocationId));
            assertEquals(rejection.getStatusCode(), replay.getStatusCode());
            assertEquals(rejection.getReason(), replay.getReason());
            var differentTarget = assertThrows(ResponseStatusException.class,
                    () -> tools.updateTicket(actor, ticket.getId() + 1, close, invocationId));
            assertEquals(409, differentTarget.getStatusCode().value());
            assertEquals("工具调用编号已经用于不同请求内容", differentTarget.getReason());

            db.update("""
                    INSERT INTO agent_tool_execution(invocation_id, user_id, tool_name, status)
                    VALUES (?, ?, 'create_support_ticket', 'PROCESSING')
                    """, legacyId, actor);
            var legacy = assertThrows(ResponseStatusException.class, () -> tools.createTicket(
                    actor, new CreateTicketRequest("旧调用", "缺少摘要", null), legacyId));
            assertEquals(409, legacy.getStatusCode().value());
            assertEquals(1, tickets.detail(actor, ticket.getId()).events().size());
            assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM support_ticket WHERE user_id=?", Integer.class, actor));
        } finally {
            db.update("DELETE FROM agent_tool_execution WHERE user_id=?", actor);
            db.update("DELETE FROM support_ticket WHERE user_id=?", actor);
            db.update("DELETE FROM `user` WHERE id=? AND username=?", actor, name);
        }
    }
}
