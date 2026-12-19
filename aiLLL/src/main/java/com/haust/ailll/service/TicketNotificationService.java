package com.haust.ailll.service;

import com.haust.ailll.entity.SupportTicketEvent;
import com.haust.ailll.mapper.SupportWorkflowMapper;
import com.haust.ailll.mapper.TicketNotificationMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class TicketNotificationService {
    private final TicketNotificationMapper notifications;
    private final SupportWorkflowMapper workflow;

    public TicketNotificationService(TicketNotificationMapper notifications, SupportWorkflowMapper workflow) {
        this.notifications = notifications;
        this.workflow = workflow;
    }

    public record Page(List<TicketNotificationMapper.Notification> items, long total, long unreadCount) {}

    // Call inside the transaction that wrote the event.
    void publish(SupportTicketEvent event, Long... recipients) {
        for (Long recipient : recipients) {
            if (recipient != null && !recipient.equals(event.getActorUserId())) {
                notifications.publish(event.getId(), recipient);
            }
        }
    }

    @Transactional(readOnly = true)
    public Page list(long actor, boolean unreadOnly, int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw new IllegalArgumentException("通知分页参数无效");
        boolean staff = TicketService.isStaffRole(workflow.findRole(actor));
        long unreadCount = notifications.count(actor, staff, true);
        long total = unreadOnly ? unreadCount : notifications.count(actor, staff, false);
        return new Page(notifications.page(actor, staff, unreadOnly, size, ((long) page - 1) * size), total, unreadCount);
    }

    @Transactional(readOnly = true)
    public long unreadCount(long actor) {
        return notifications.count(actor, TicketService.isStaffRole(workflow.findRole(actor)), true);
    }

    @Transactional
    public void read(long actor, long id) {
        boolean staff = TicketService.isStaffRole(workflow.findRole(actor));
        if (notifications.markRead(actor, staff, id) == 0 && notifications.findVisible(actor, staff, id) == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到该通知");
        }
    }
}
