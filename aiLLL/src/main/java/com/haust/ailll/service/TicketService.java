package com.haust.ailll.service;

import com.haust.ailll.dto.agenttool.CreateTicketRequest;
import com.haust.ailll.entity.SupportTicket;
import com.haust.ailll.entity.SupportTicketEvent;
import com.haust.ailll.mapper.SupportTicketMapper;
import com.haust.ailll.mapper.SupportWorkflowMapper;
import com.haust.ailll.mapper.UserMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.Set;

@Service
@Transactional
public class TicketService {
    private static final Set<String> STATUSES = Set.of("OPEN", "IN_PROGRESS", "RESOLVED", "CLOSED");
    private static final DateTimeFormatter DEADLINE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private enum Priority {
        LOW("低", 120), MEDIUM("普通", 72), HIGH("高", 24), URGENT("紧急", 4);
        final String label;
        final int hours;
        Priority(String label, int hours) {
            this.label = label;
            this.hours = hours;
        }
    }
    private final SupportTicketMapper tickets;
    private final SupportWorkflowMapper workflow;
    private final UserMapper users;

    public TicketService(SupportTicketMapper tickets, SupportWorkflowMapper workflow, UserMapper users) {
        this.tickets = tickets;
        this.workflow = workflow;
        this.users = users;
    }

    public record Page(List<SupportTicket> items, long total) {}
    public record Detail(SupportTicket ticket, List<SupportTicketEvent> events) {}

    public SupportTicket create(long userId, CreateTicketRequest input) {
        return createFor(userId, userId, input);
    }

    SupportTicket createFor(long owner, long actor, CreateTicketRequest input) {
        SupportTicket ticket = new SupportTicket();
        ticket.setUserId(owner);
        ticket.setTitle(input.title().trim());
        ticket.setDescription(input.description().trim());
        ticket.setPriority(input.priority() == null ? "MEDIUM" : input.priority());
        ticket.setStatus("OPEN");
        tickets.insert(ticket);
        workflow.insertTicketDetail(ticket.getId(), input.category() == null ? "OTHER" : input.category(),
                clean(input.productModel()), LocalDateTime.now().plusHours(Priority.valueOf(ticket.getPriority()).hours),
                input.knowledgeConfidence(), clean(input.escalationReason()));
        String event = actor == owner ? "用户创建支持工单" : "管理员代用户创建工单";
        workflow.insertTicketEvent(ticket.getId(), actor, "CREATED", null, "OPEN", event);
        return tickets.findOwned(ticket.getId(), owner);
    }

    @Transactional(readOnly = true)
    public Page list(long actor, boolean queue, String status, int page, int size) {
        if (page < 1 || size < 1 || size > 100 || (status != null && !STATUSES.contains(status))) {
            throw new IllegalArgumentException("状态或分页参数无效");
        }
        if (queue) requireStaff(actor);
        Long owner = queue ? null : actor;
        return new Page(tickets.page(owner, status, ((long) page - 1) * size, size), tickets.count(owner, status));
    }

    @Transactional(readOnly = true)
    public Detail detail(long actor, long id) {
        SupportTicket ticket = readable(actor, id);
        return new Detail(ticket, workflow.timeline(id));
    }

    public SupportTicket changePriority(long actor, long id, int version, String priority) {
        requireStaff(actor);
        SupportTicket ticket = readable(actor, id);
        if (!Objects.equals(ticket.getAssignedTo(), actor)) throw forbidden("仅接单客服可调整优先级");
        requireState("IN_PROGRESS".equals(ticket.getStatus()) && ticket.getVersion() == version);
        if (priority.equals(ticket.getPriority())) return ticket;
        return saveEdit(ticket, actor, priority);
    }

    // Both callers have checked who may edit this ticket. The versioned write serializes
    // subsequent changes to the deadline and timeline within the caller's transaction.
    SupportTicket saveEdit(SupportTicket ticket, long actor, String priority) {
        String previous = ticket.getPriority();
        boolean priorityChanged = priority != null && !priority.equals(previous);
        if (priorityChanged) ticket.setPriority(priority);
        if (tickets.updateOwned(ticket) != 1) throw conflict();
        String event = "UPDATED";
        String content = "用户通过支持 Agent 更新工单";
        if (priorityChanged) {
            Priority from = Priority.valueOf(previous);
            Priority to = Priority.valueOf(priority);
            // V2 tickets without an accompanying detail row use the original creation promise.
            LocalDateTime original = ticket.getSlaDueAt() == null
                    ? ticket.getCreatedAt().plusHours(from.hours) : ticket.getSlaDueAt();
            LocalDateTime deadline = original;
            if (to.hours < from.hours) {
                LocalDateTime candidate = LocalDateTime.now().withNano(0).plusHours(to.hours);
                if (candidate.isBefore(original)) deadline = candidate;
            }
            if (!deadline.equals(ticket.getSlaDueAt())) workflow.saveDeadline(ticket.getId(), deadline);
            event = "PRIORITY_CHANGED";
            content = "优先级从" + from.label + "调整为" + to.label + "，处理期限为 " + deadline.format(DEADLINE_FORMAT);
        }
        workflow.insertTicketEvent(ticket.getId(), actor, event, ticket.getStatus(), ticket.getStatus(), content);
        return tickets.findById(ticket.getId());
    }

    public SupportTicket act(long actor, long id, String action, int version, String note) {
        if ("claim".equals(action)) {
            if (users.lockActive(actor) == null) throw forbidden("账号已停用");
            requireStaff(actor);
        }
        SupportTicket ticket = readable(actor, id);
        String from = ticket.getStatus();
        boolean owner = Objects.equals(actor, ticket.getUserId());
        String content = clean(note);
        String to = from;
        String event;
        switch (action) {
            case "claim" -> {
                // Older Agent workflows could leave an IN_PROGRESS ticket without an assignee.
                requireState(("OPEN".equals(from) || "IN_PROGRESS".equals(from)) && ticket.getAssignedTo() == null);
                to = "IN_PROGRESS";
                event = "CLAIMED";
                content = "客服接单";
            }
            case "reply", "resolve" -> {
                boolean resolve = "resolve".equals(action);
                if (resolve || !owner) {
                    requireStaff(actor);
                    if (!Objects.equals(actor, ticket.getAssignedTo())) throw forbidden("仅接单客服可处理此工单");
                }
                requireState("IN_PROGRESS".equals(from));
                requireContent(content);
                event = resolve ? "RESOLVED" : "REPLIED";
                if (resolve) to = "RESOLVED";
            }
            case "close", "reopen" -> {
                if (!owner) throw forbidden("仅提单人可确认处理结果");
                requireState("RESOLVED".equals(from));
                if ("close".equals(action)) {
                    event = "CLOSED";
                    to = "CLOSED";
                    content = "用户确认关闭工单";
                } else {
                    requireContent(content);
                    event = "REOPENED";
                    to = "IN_PROGRESS";
                }
            }
            default -> throw new IllegalArgumentException("未知工单操作");
        }
        if (tickets.advance(id, version, from, to) != 1) throw conflict();
        if ("claim".equals(action) && tickets.assign(id, actor) != 1) throw conflict();
        workflow.insertTicketEvent(id, actor, event, from, to, content);
        return tickets.findById(id);
    }

    private SupportTicket readable(long actor, long id) {
        SupportTicket ticket = tickets.findById(id);
        if (ticket == null || (!Objects.equals(ticket.getUserId(), actor) && !staff(actor))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到该工单");
        }
        return ticket;
    }

    private boolean staff(long actor) {
        String role = workflow.findRole(actor);
        return "SUPPORT_AGENT".equals(role) || "ADMIN".equals(role);
    }

    private void requireStaff(long actor) {
        if (!staff(actor)) throw forbidden("此操作需要客服权限");
    }

    private static void requireState(boolean valid) {
        if (!valid) throw conflict();
    }

    static ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "工单已更新或当前状态不允许此操作，请核对最新详情");
    }

    private static ResponseStatusException forbidden(String message) {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, message);
    }

    private static void requireContent(String content) {
        if (content == null) throw new IllegalArgumentException("请填写回复、处理结果或退回原因");
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

}
