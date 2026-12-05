package com.haust.ailll;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.haust.ailll.config.JacksonConfig;
import com.haust.ailll.dto.agenttool.CreateTicketRequest;
import com.haust.ailll.entity.SupportTicket;
import com.haust.ailll.mapper.AgentToolExecutionMapper;
import com.haust.ailll.mapper.NotificationOutboxMapper;
import com.haust.ailll.mapper.SupportTicketMapper;
import com.haust.ailll.mapper.SupportWorkflowMapper;
import com.haust.ailll.mapper.UserMapper;
import com.haust.ailll.service.AgentToolService;
import com.haust.ailll.service.TicketService;
import com.haust.ailll.service.AgentExecutionAuditService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.LocalDateTime;
import java.util.Map;

class AgentToolServiceTests {

    @Test
    void createTicketReservesIdempotencyKeyBeforeBusinessWrite() throws Exception {
        UserMapper userMapper = mock(UserMapper.class);
        SupportTicketMapper ticketMapper = mock(SupportTicketMapper.class);
        NotificationOutboxMapper notificationMapper = mock(NotificationOutboxMapper.class);
        AgentToolExecutionMapper executionMapper = mock(AgentToolExecutionMapper.class);
        SupportWorkflowMapper workflowMapper = mock(SupportWorkflowMapper.class);
        AgentExecutionAuditService auditService = new AgentExecutionAuditService(executionMapper);
        PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        ObjectMapper objectMapper = new JacksonConfig().legacyObjectMapper();
        AgentToolService service = new AgentToolService(
                userMapper, ticketMapper, notificationMapper, workflowMapper, executionMapper,
                auditService, transactionManager, objectMapper, new TicketService(ticketMapper, workflowMapper, userMapper));

        String invocationId = "11111111-1111-1111-1111-111111111111";
        when(executionMapper.reserve(invocationId, 7L, "create_support_ticket")).thenReturn(1, 0);
        when(executionMapper.complete(eq(invocationId), anyString())).thenReturn(1);
        doAnswer(invocation -> {
            SupportTicket ticket = invocation.getArgument(0);
            ticket.setId(42L);
            return 1;
        }).when(ticketMapper).insert(any(SupportTicket.class));
        SupportTicket stored = new SupportTicket();
        stored.setId(42L);
        stored.setUserId(7L);
        stored.setTitle("无法回充");
        stored.setDescription("机器人无法回到充电座");
        stored.setPriority("HIGH");
        stored.setStatus("OPEN");
        stored.setCreatedAt(LocalDateTime.of(2026, 9, 22, 12, 0));
        stored.setUpdatedAt(LocalDateTime.of(2026, 9, 22, 12, 5));
        stored.setSlaDueAt(LocalDateTime.of(2026, 9, 23, 12, 0));
        when(ticketMapper.findOwned(42L, 7L)).thenReturn(stored);

        LocalDateTime beforeCreate = LocalDateTime.now();
        Object result = service.createTicket(
                7L,
                new CreateTicketRequest("无法回充", "机器人无法回到充电座", "HIGH"),
                invocationId);

        assertSame(stored, result);
        verify(executionMapper).reserve(invocationId, 7L, "create_support_ticket");
        verify(ticketMapper).insert(any(SupportTicket.class));
        ArgumentCaptor<LocalDateTime> slaDueAt = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(workflowMapper).insertTicketDetail(
                eq(42L), eq("OTHER"), isNull(), slaDueAt.capture(), isNull(), isNull());
        assertTrue(slaDueAt.getValue().isAfter(beforeCreate.plusHours(23)));
        assertTrue(slaDueAt.getValue().isBefore(beforeCreate.plusHours(25)));
        verify(workflowMapper).insertTicketEvent(
                eq(42L), eq(7L), eq("CREATED"), isNull(), eq("OPEN"), anyString());
        ArgumentCaptor<String> responseJson = ArgumentCaptor.forClass(String.class);
        verify(executionMapper).complete(eq(invocationId), responseJson.capture());
        var saved = objectMapper.readTree(responseJson.getValue());
        assertEquals("2026-09-22T12:00:00", saved.get("createdAt").asText());
        assertEquals("2026-09-22T12:05:00", saved.get("updatedAt").asText());
        assertEquals("2026-09-23T12:00:00", saved.get("slaDueAt").asText());
        when(executionMapper.findById(invocationId)).thenReturn(Map.of(
                "user_id", 7L, "tool_name", "create_support_ticket", "status", "SUCCEEDED",
                "response_json", responseJson.getValue()));
        var replay = assertInstanceOf(Map.class, service.createTicket(
                7L, new CreateTicketRequest("无法回充", "机器人无法回到充电座", "HIGH"), invocationId));
        assertEquals("2026-09-22T12:00:00", replay.get("createdAt"));
        verify(ticketMapper, times(1)).insert(any(SupportTicket.class));
    }

    @Test
    void failedBusinessTransactionIsKeptInIndependentAuditRecord() {
        UserMapper userMapper = mock(UserMapper.class);
        SupportTicketMapper ticketMapper = mock(SupportTicketMapper.class);
        NotificationOutboxMapper notificationMapper = mock(NotificationOutboxMapper.class);
        AgentToolExecutionMapper executionMapper = mock(AgentToolExecutionMapper.class);
        SupportWorkflowMapper workflowMapper = mock(SupportWorkflowMapper.class);
        AgentExecutionAuditService auditService = new AgentExecutionAuditService(executionMapper);
        PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        AgentToolService service = new AgentToolService(
                userMapper, ticketMapper, notificationMapper, workflowMapper, executionMapper,
                auditService, transactionManager, new ObjectMapper(), new TicketService(ticketMapper, workflowMapper, userMapper));

        String invocationId = "22222222-2222-2222-2222-222222222222";
        when(executionMapper.reserve(invocationId, 7L, "create_support_ticket")).thenReturn(1);
        doThrow(new IllegalStateException("database unavailable"))
                .when(ticketMapper).insert(any(SupportTicket.class));

        assertThrows(IllegalStateException.class, () -> service.createTicket(
                7L,
                new CreateTicketRequest("无法回充", "机器人无法回到充电座", "HIGH"),
                invocationId));

        verify(transactionManager).rollback(any());
        verify(executionMapper).fail(invocationId, "database unavailable");
        verify(executionMapper, never()).complete(eq(invocationId), anyString());
    }
}
