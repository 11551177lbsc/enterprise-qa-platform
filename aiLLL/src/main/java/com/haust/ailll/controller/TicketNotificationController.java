package com.haust.ailll.controller;

import com.haust.ailll.service.TicketNotificationService;
import com.haust.ailll.util.ResultUtil;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/support/notifications")
public class TicketNotificationController {
    private final TicketNotificationService notifications;

    public TicketNotificationController(TicketNotificationService notifications) {
        this.notifications = notifications;
    }

    @GetMapping
    public ResultUtil list(@RequestAttribute("authenticatedUserId") long actor,
                           @RequestParam(defaultValue = "false") boolean unreadOnly,
                           @RequestParam(defaultValue = "1") int page,
                           @RequestParam(defaultValue = "20") int size) {
        return ResultUtil.success(notifications.list(actor, unreadOnly, page, size));
    }

    @GetMapping("/unread-count")
    public ResultUtil unreadCount(@RequestAttribute("authenticatedUserId") long actor) {
        return ResultUtil.success(notifications.unreadCount(actor));
    }

    @PatchMapping("/{id}/read")
    public ResultUtil read(@RequestAttribute("authenticatedUserId") long actor, @PathVariable long id) {
        notifications.read(actor, id);
        return ResultUtil.success(null);
    }
}
