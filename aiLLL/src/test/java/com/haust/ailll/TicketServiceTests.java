package com.haust.ailll;

import com.haust.ailll.entity.SupportTicket;
import com.haust.ailll.mapper.SupportTicketMapper;
import com.haust.ailll.mapper.SupportWorkflowMapper;
import com.haust.ailll.mapper.UserMapper;
import com.haust.ailll.service.TicketService;
import com.haust.ailll.service.TicketNotificationService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TicketServiceTests {
    private final SupportTicketMapper tickets = mock(SupportTicketMapper.class);
    private final SupportWorkflowMapper workflow = mock(SupportWorkflowMapper.class);
    private final UserMapper users = mock(UserMapper.class);
    private final TicketService service = new TicketService(tickets, workflow, users, mock(TicketNotificationService.class));
    private final long id = 12L, owner = 2L, agent = 7L;

    private void given(String status, Long assignee) {
        var ticket = new SupportTicket();
        ticket.setId(id);
        ticket.setUserId(owner);
        ticket.setAssignedTo(assignee);
        ticket.setStatus(status);
        ticket.setVersion(3);
        when(tickets.findById(id)).thenReturn(ticket);
        when(workflow.findRole(agent)).thenReturn("SUPPORT_AGENT");
        when(users.lockActive(agent)).thenReturn(agent);
    }

    @Test void claimUsesVersionShownOnPageAndSkipsEventOnConflict() {
        given("OPEN", null);
        var ex = assertThrows(ResponseStatusException.class, () -> service.act(agent, id, "claim", 2, null));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(tickets).advance(id, 2, "OPEN", "IN_PROGRESS");
        verify(tickets, never()).assign(anyLong(), anyLong());
        verify(workflow, never()).insertTicketEvent(any(), any(), any(), any(), any(), any());
    }

    @Test void legacyUnassignedInProgressTicketCanBeClaimed() {
        given("IN_PROGRESS", null);
        when(tickets.advance(id, 3, "IN_PROGRESS", "IN_PROGRESS")).thenReturn(1);
        when(tickets.assign(id, agent)).thenReturn(1);
        service.act(agent, id, "claim", 3, null);
        verify(workflow).insertTicketEvent(id, agent, "CLAIMED", "IN_PROGRESS", "IN_PROGRESS", "客服接单");
    }

    @Test void onlyAssigneeCanResolveAndOnlyOwnerCanConfirm() {
        given("IN_PROGRESS", 88L);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> service.act(agent, id, "resolve", 3, "已处理")).getStatusCode());
        given("RESOLVED", agent);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> service.act(agent, id, "close", 3, null)).getStatusCode());
        assertThrows(IllegalArgumentException.class, () -> service.act(owner, id, "reopen", 3, " "));
        verify(tickets, never()).advance(anyLong(), anyInt(), anyString(), anyString());
    }

    @Test void otherUserCannotReadDetailsOrQueue() {
        given("OPEN", null);
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.detail(99L, id)).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> service.list(owner, true, null, 1, 20)).getStatusCode());
        verify(workflow, never()).timeline(id);
    }
}
