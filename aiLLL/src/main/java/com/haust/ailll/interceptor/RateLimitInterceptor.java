package com.haust.ailll.interceptor;

import com.haust.ailll.service.RateLimitService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

@Component
public class RateLimitInterceptor implements HandlerInterceptor {

    @Autowired
    private RateLimitService rateLimitService;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        Object actor = request.getAttribute("authenticatedUserId");
        String userId = actor == null ? "anonymous" : actor.toString();
        String path = request.getServletPath();
        boolean workbench = path.equals("/api/support/me") || path.equals("/api/support/tickets")
                || path.startsWith("/api/support/tickets/")
                || path.startsWith("/api/support/admin/")
                || path.equals("/api/support/notifications") || path.startsWith("/api/support/notifications/")
                || ("GET".equals(request.getMethod()) && path.startsWith("/api/agent/runs/"));
        boolean allowed = workbench ? rateLimitService.allowWorkbench(userId) : rateLimitService.isAllowed(userId);
        if (!allowed) {
            response.setStatus(429);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"error\":\"Too Many Requests\"}");
            return false;
        }
        return true;
    }
}

