package com.haust.ailll.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.haust.ailll.dto.agenttool.CreateTicketRequest;
import com.haust.ailll.dto.agenttool.NotificationRequest;
import com.haust.ailll.dto.agenttool.UpdateTicketRequest;
import com.haust.ailll.dto.agenttool.UserProfileResponse;
import com.haust.ailll.entity.SupportTicket;
import com.haust.ailll.entity.User;
import com.haust.ailll.mapper.NotificationOutboxMapper;
import com.haust.ailll.mapper.AgentToolExecutionMapper;
import com.haust.ailll.mapper.SupportTicketMapper;
import com.haust.ailll.mapper.SupportWorkflowMapper;
import com.haust.ailll.mapper.UserMapper;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.function.Supplier;

@Service
public class AgentToolService {

    private final UserMapper userMapper;
    private final SupportTicketMapper ticketMapper;
    private final NotificationOutboxMapper notificationMapper;
    private final SupportWorkflowMapper workflowMapper;
    private final AgentToolExecutionMapper executionMapper;
    private final AgentExecutionAuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final TransactionTemplate businessTransaction;
    private final ObjectMapper objectMapper;
    private final TicketService tickets;

    public AgentToolService(UserMapper userMapper,
                            SupportTicketMapper ticketMapper,
                            NotificationOutboxMapper notificationMapper,
                            SupportWorkflowMapper workflowMapper,
                            AgentToolExecutionMapper executionMapper,
                            AgentExecutionAuditService auditService,
                            PlatformTransactionManager transactionManager,
                            ObjectMapper objectMapper,
                            TicketService tickets) {
        this.userMapper = userMapper;
        this.ticketMapper = ticketMapper;
        this.notificationMapper = notificationMapper;
        this.workflowMapper = workflowMapper;
        this.executionMapper = executionMapper;
        this.auditService = auditService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.businessTransaction = new TransactionTemplate(transactionManager);
        this.businessTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        this.objectMapper = objectMapper;
        this.tickets = tickets;
    }

    public Object currentUser(Long userId, String invocationId) {
        return idempotent(invocationId, userId, "get_current_user_profile", null, () -> {
            User user = requireUser(userId);
            return new UserProfileResponse(user.getId(), user.getUsername(), user.getEmail());
        });
    }

    public Object listTickets(Long userId, String invocationId) {
        return idempotent(invocationId, userId, "list_support_tickets", null, () -> ticketMapper.findByUserId(userId));
    }

    public Object getTicket(Long userId, Long ticketId, String invocationId) {
        return idempotent(invocationId, userId, "get_support_ticket", ticketId, () -> requireTicket(userId, ticketId));
    }

    public Object ticketTimeline(Long userId, Long ticketId, String invocationId) {
        return idempotent(invocationId, userId, "get_ticket_timeline", ticketId, () -> {
            requireTicket(userId, ticketId);
            return workflowMapper.findOwnedTimeline(userId, ticketId);
        });
    }

    public Object createTicket(Long userId, CreateTicketRequest request, String invocationId) {
        return idempotent(invocationId, userId, "create_support_ticket", request, () -> tickets.create(userId, request));
    }

    public Object previewTicketUpdate(long actor, long ticketId, UpdateTicketRequest request) {
        return tickets.previewUpdate(actor, ticketId, closeRequested(request));
    }

    public Object updateTicket(Long userId, Long ticketId, UpdateTicketRequest request, String invocationId) {
        return idempotent(invocationId, userId, "update_support_ticket", new TicketUpdate(ticketId, request), () -> {
            if (request.version() == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "审批缺少工单版本，请重新发起操作");
            }
            return closeRequested(request)
                    ? tickets.act(userId, ticketId, "close", request.version(), null)
                    : tickets.changePriority(userId, ticketId, request.version(), request.priority());
        });
    }

    private record TicketUpdate(long ticketId, UpdateTicketRequest request) {}

    private static boolean closeRequested(UpdateTicketRequest request) {
        if (request.title() == null && request.description() == null) {
            if ("CLOSED".equals(request.status()) && request.priority() == null) return true;
            if (request.status() == null && request.priority() != null) return false;
        }
        throw new IllegalArgumentException("问答仅支持单独调整优先级或确认关闭，请在工单工作台执行其他操作");
    }

    public Object enqueueNotification(Long userId, NotificationRequest request, String invocationId) {
        return idempotent(invocationId, userId, "send_ticket_notification", request, () -> {
            SupportTicket ticket = requireTicket(userId, request.ticketId());
            String channel = request.channel() == null ? "IN_APP" : request.channel();
            String payload = writeJson(Map.of(
                    "ticketId", ticket.getId(),
                    "title", ticket.getTitle(),
                    "status", ticket.getStatus()
            ));
            notificationMapper.insert(userId, ticket.getId(), channel, payload, invocationId);
            return Map.of(
                    "queued", true,
                    "channel", channel,
                    "ticketId", ticket.getId(),
                    "note", "通知仅写入 outbox，当前版本不会直接发送外部邮件"
            );
        });
    }

    private record Outcome(Object result, ResponseStatusException rejection) {}

    private Object idempotent(String invocationId, long userId, String toolName, Object request, Supplier<Object> action) {
        validateInvocationId(invocationId);
        String digest = requestDigest(request);
        auditService.reserve(invocationId, userId, toolName, digest);
        Outcome outcome = transactionTemplate.execute(status -> {
            // The lock is held until the tool's MySQL changes and the saved outcome commit together.
            var existing = executionMapper.lockById(invocationId);
            if (existing == null) {
                throw new IllegalStateException("找不到已登记的工具调用");
            }
            if (existing.userId() != userId || !toolName.equals(existing.toolName())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "工具调用编号已经被使用");
            }
            if (existing.requestDigest() == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "历史工具调用缺少请求摘要，请先核对原操作结果");
            }
            if (!digest.equals(existing.requestDigest())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "工具调用编号已经用于不同请求内容");
            }
            return switch (existing.status()) {
                case "SUCCEEDED" -> new Outcome(readJson(existing.responseJson()), null);
                case "FAILED" -> new Outcome(null, new ResponseStatusException(
                        HttpStatusCode.valueOf(existing.errorHttpStatus()), existing.errorMessage()));
                case "PROCESSING" -> executePending(invocationId, action);
                default -> throw new IllegalStateException("未知的工具调用状态");
            };
        });
        if (outcome.rejection() != null) throw outcome.rejection();
        return outcome.result();
    }

    private Outcome executePending(String invocationId, Supplier<Object> action) {
        Object result;
        try {
            // A business rejection rolls back to the savepoint, leaving the locked audit row writable.
            result = businessTransaction.execute(status -> action.get());
        } catch (ResponseStatusException ex) {
            if (!ex.getStatusCode().is4xxClientError()) throw ex;
            return recordRejection(invocationId, ex.getStatusCode(), ex.getReason());
        } catch (IllegalArgumentException ex) {
            return recordRejection(invocationId, HttpStatus.BAD_REQUEST, ex.getMessage());
        } catch (SecurityException ex) {
            return recordRejection(invocationId, HttpStatus.FORBIDDEN, ex.getMessage());
        }
        if (executionMapper.complete(invocationId, writeJson(result)) != 1) {
            throw new IllegalStateException("工具审计记录完成状态更新失败");
        }
        return new Outcome(result, null);
    }

    private Outcome recordRejection(String invocationId, HttpStatusCode status, String message) {
        String reason = message == null ? "请求失败" : abbreviate(message);
        if (executionMapper.fail(invocationId, status.value(), reason) != 1) {
            throw new IllegalStateException("工具审计记录失败状态更新失败");
        }
        return new Outcome(null, new ResponseStatusException(status, reason));
    }

    private String requestDigest(Object request) {
        try {
            byte[] args = objectMapper.writer(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).writeValueAsBytes(request);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(args));
        } catch (Exception ex) {
            throw new IllegalStateException("工具请求摘要生成失败", ex);
        }
    }

    private User requireUser(Long userId) {
        User user = userMapper.findById(userId);
        if (user == null) throw new IllegalArgumentException("用户不存在");
        return user;
    }

    private SupportTicket requireTicket(Long userId, Long ticketId) {
        SupportTicket ticket = ticketMapper.findOwned(ticketId, userId);
        if (ticket == null) throw new IllegalArgumentException("工单不存在或无权访问");
        return ticket;
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("结果序列化失败", ex);
        }
    }

    private Object readJson(String value) {
        try {
            return objectMapper.readValue(value, new TypeReference<Object>() { });
        } catch (Exception ex) {
            throw new IllegalStateException("历史幂等结果解析失败", ex);
        }
    }

    private static void validateInvocationId(String value) {
        if (value == null || !value.matches("[A-Za-z0-9-]{16,64}")) {
            throw new IllegalArgumentException("X-Agent-Invocation-Id 格式无效");
        }
    }

    private static String abbreviate(String value) {
        return value.length() <= 500 ? value : value.substring(0, 500);
    }

}
