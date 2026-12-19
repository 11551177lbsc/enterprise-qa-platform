package com.haust.ailll.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.haust.ailll.dto.agenttool.CreateTicketRequest;
import com.haust.ailll.entity.SupportTicket;
import com.haust.ailll.mapper.SupportTicketMapper;
import com.haust.ailll.mapper.TicketSubmissionMapper;
import com.haust.ailll.mapper.UserMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class TicketSubmissionService {
    private final TicketService tickets;
    private final UserMapper users;
    private final TicketSubmissionMapper submissions;
    private final SupportTicketMapper ticketMapper;
    private final ObjectMapper json;

    public TicketSubmissionService(TicketService tickets, UserMapper users, TicketSubmissionMapper submissions,
                                   SupportTicketMapper ticketMapper, ObjectMapper json) {
        this.tickets = tickets;
        this.users = users;
        this.submissions = submissions;
        this.ticketMapper = ticketMapper;
        this.json = json;
    }

    private record ConfirmedRequest(long owner, CreateTicketRequest ticket) {}

    @Transactional
    public SupportTicket create(long actor, long owner, UUID key, CreateTicketRequest input) {
        // Every submission by the same actor takes this lock. Lock both IDs in order for delegated submissions.
        lockActive(Math.min(actor, owner), actor);
        if (actor != owner) lockActive(Math.max(actor, owner), actor);
        String product = input.productModel();
        var request = new CreateTicketRequest(input.title().trim(), input.description().trim(),
                input.priority() == null ? "MEDIUM" : input.priority(),
                input.category() == null ? "OTHER" : input.category(),
                product == null || product.isBlank() ? null : product.trim(), null, null);
        if (key == null) return tickets.createFor(owner, actor, request);

        String requestId = key.toString();
        String digest = digest(new ConfirmedRequest(owner, request));
        var existing = submissions.find(actor, requestId);
        if (existing != null) {
            if (!existing.requestDigest().equals(digest)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "此提交编号已经用于不同内容，请核对后重新提交");
            }
            var ticket = ticketMapper.readCurrent(existing.ticketId());
            if (ticket == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "原工单已删除，请新建工单");
            return ticket;
        }

        SupportTicket ticket = tickets.createFor(owner, actor, request);
        submissions.insert(actor, requestId, digest, ticket.getId());
        return ticket;
    }

    private void lockActive(long id, long actor) {
        if (users.lockActive(id) != null) return;
        if (id == actor) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "账号已停用");
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "提单账号不存在或已停用");
    }

    private String digest(ConfirmedRequest request) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(request)));
        } catch (Exception ex) {
            throw new IllegalStateException("工单请求摘要生成失败", ex);
        }
    }
}
