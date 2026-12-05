package com.haust.ailll;

import com.haust.ailll.client.AgentRunClient;
import com.haust.ailll.dto.agenttool.CreateTicketRequest;
import com.haust.ailll.mapper.SupportWorkflowMapper;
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

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "WORKBENCH_MYSQL_TEST", matches = "true")
class TicketMySqlIT {
    @Autowired TicketService tickets;
    @Autowired TicketQuestionService questions;
    @Autowired JdbcTemplate db;
    @MockitoSpyBean SupportWorkflowMapper workflow;
    @MockitoBean AgentRunClient agent;

    @Test void transferredTicketKeepsItsSourceAndOnlyCreatesOneTicket() {
        assertEquals("ailll_agent_test", db.queryForObject("SELECT DATABASE()", String.class));
        String name = "wbcheck_" + UUID.randomUUID();
        db.update("INSERT INTO `user`(username,password) VALUES(?,?)", name, "unused-test-account");
        long actor = db.queryForObject("SELECT id FROM `user` WHERE username=?", Long.class, name);
        var runId = UUID.randomUUID();
        String agentJson = """
                {"runId":"%s","userId":%s,"status":"completed","input":"原始问题",
                 "resolution":{"outcome":"answered","ticketDraft":null},
                 "citations":[{"chunkId":"1","source":"设备手册","excerpt":"检查指示灯"}]}
                """.formatted(runId, actor);
        when(agent.read("Bearer fixture", runId)).thenReturn(ResponseEntity.ok(agentJson.getBytes(StandardCharsets.UTF_8)));
        try {
            var draft = questions.preview(actor, runId, "Bearer fixture");
            assertEquals("原始问题", draft.draft().title());
            var form = new CreateTicketRequest("回充失败；重启后仍报错", "已确认的描述", "MEDIUM");
            var first = questions.submit(actor, runId, "Bearer fixture", form, "已清洁触点", true);
            var second = questions.submit(actor, runId, "Bearer fixture", form, "另一份草稿", false);
            assertEquals(first, second);
            var detail = questions.detail(actor, first.ticketId());
            assertEquals(form.title(), detail.ticket().getTitle());
            assertEquals("已清洁触点", detail.origin().attemptedSteps());
            assertEquals(draft.references(), detail.origin().references());
            assertEquals(1, detail.events().size());
            assertEquals(1, tickets.list(actor, false, null, 1, 20).total());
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
}
