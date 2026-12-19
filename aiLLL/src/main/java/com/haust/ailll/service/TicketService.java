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
    private static final Set<String> SCOPES = Set.of("submitted", "assigned", "unassigned", "all");
    private static final Set<String> SLA_FILTERS = Set.of("OVERDUE", "DUE_SOON");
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
    private final TicketNotificationService notifications;

    public TicketService(SupportTicketMapper tickets, SupportWorkflowMapper workflow, UserMapper users,
                         TicketNotificationService notifications) {
        this.tickets = tickets;
        this.workflow = workflow;
        this.users = users;
        this.notifications = notifications;
    }

    public record Page(List<SupportTicket> items, long total) {}
    public record Detail(SupportTicket ticket, List<SupportTicketEvent> events) {}
    public record UpdatePreview(int version, String title, String status, String priority, String resolution) {}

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
        var created = workflow.insertTicketEvent(ticket.getId(), actor, "CREATED", null, "OPEN", event);
        if (owner != actor) notifications.publish(created, owner);
        return tickets.findOwned(ticket.getId(), owner);
    }

    @Transactional(readOnly = true)
    public Page list(long actor, boolean queue, String status, int page, int size) {
        return list(actor, queue ? "all" : "submitted", status, null, page, size);
    }

    @Transactional(readOnly = true)
    public Page list(long actor, String scope, String status, String sla, int page, int size) {
        if (page < 1 || size < 1 || size > 100 || (status != null && !STATUSES.contains(status))) {
            throw new IllegalArgumentException("状态或分页参数无效");
        }
        if (!SCOPES.contains(scope)) throw new IllegalArgumentException("工单范围无效");
        if (sla != null && !SLA_FILTERS.contains(sla)) throw new IllegalArgumentException("处理期限筛选无效");
        if (!"submitted".equals(scope)) requireStaff(actor);
        Long owner = "submitted".equals(scope) ? actor : null;
        Long assignee = "assigned".equals(scope) ? actor : null;
        boolean unassigned = "unassigned".equals(scope);
        LocalDateTime asOf = LocalDateTime.now().withNano(0);
        return new Page(tickets.page(owner, assignee, unassigned, status, sla, asOf, ((long) page - 1) * size, size),
                tickets.count(owner, assignee, unassigned, status, sla, asOf));
    }

    @Transactional(readOnly = true)
    public Detail detail(long actor, long id) {
        SupportTicket ticket = readable(actor, id);
        return new Detail(ticket, workflow.timeline(id));
    }

    public SupportTicket changePriority(long actor, long id, int version, String priority) {
        SupportTicket ticket = requirePriorityChange(actor, id);
        requireState(ticket.getVersion() == version);
        if (priority.equals(ticket.getPriority())) return ticket;
        return savePriority(ticket, actor, priority);
    }

    @Transactional(readOnly = true)
    public UpdatePreview previewUpdate(long actor, long id, boolean close) {
        SupportTicket ticket = close ? readable(actor, id) : requirePriorityChange(actor, id);
        String resolution = null;
        if (close) {
            requireOwnerConfirmation(ticket, actor);
            for (SupportTicketEvent entry : workflow.timeline(id)) {
                if ("RESOLVED".equals(entry.getEventType())) resolution = entry.getContent();
            }
        }
        return new UpdatePreview(ticket.getVersion(), ticket.getTitle(), ticket.getStatus(),
                ticket.getPriority(), resolution);
    }

    private SupportTicket requirePriorityChange(long actor, long id) {
        requireStaff(actor);
        SupportTicket ticket = readable(actor, id);
        if (!Objects.equals(ticket.getAssignedTo(), actor)) throw forbidden("仅接单客服可调整优先级");
        requireState("IN_PROGRESS".equals(ticket.getStatus()));
        return ticket;
    }

    private SupportTicket savePriority(SupportTicket ticket, long actor, String priority) {
        Priority from = Priority.valueOf(ticket.getPriority());
        Priority to = Priority.valueOf(priority);
        ticket.setPriority(priority);
        if (tickets.updateOwned(ticket) != 1) throw conflict();
        // V2 tickets without an accompanying detail row use the original creation promise.
        LocalDateTime deadline = ticket.getSlaDueAt() == null
                ? ticket.getCreatedAt().plusHours(from.hours) : ticket.getSlaDueAt();
        if (to.hours < from.hours) {
            LocalDateTime candidate = LocalDateTime.now().withNano(0).plusHours(to.hours);
            if (candidate.isBefore(deadline)) deadline = candidate;
        }
        if (!deadline.equals(ticket.getSlaDueAt())) workflow.saveDeadline(ticket.getId(), deadline);
        String content = "优先级从" + from.label + "调整为" + to.label + "，处理期限为 " + deadline.format(DEADLINE_FORMAT);
        var event = workflow.insertTicketEvent(
                ticket.getId(), actor, "PRIORITY_CHANGED", ticket.getStatus(), ticket.getStatus(), content);
        notifications.publish(event, ticket.getUserId());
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
                requireOwnerConfirmation(ticket, actor);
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
        var savedEvent = workflow.insertTicketEvent(id, actor, event, from, to, content);
        Long recipient = switch (action) {
            case "claim", "resolve" -> ticket.getUserId();
            case "reply" -> owner ? ticket.getAssignedTo() : ticket.getUserId();
            case "close", "reopen" -> ticket.getAssignedTo();
            default -> throw new IllegalStateException("缺少工单通知规则");
        };
        notifications.publish(savedEvent, recipient);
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
        return isStaffRole(workflow.findRole(actor));
    }

    static boolean isStaffRole(String role) {
        return "SUPPORT_AGENT".equals(role) || "ADMIN".equals(role);
    }

    private static void requireOwnerConfirmation(SupportTicket ticket, long actor) {
        if (!Objects.equals(ticket.getUserId(), actor)) throw forbidden("仅提单人可确认处理结果");
        requireState("RESOLVED".equals(ticket.getStatus()));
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
