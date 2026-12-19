package com.haust.ailll.service;

import com.haust.ailll.dto.agenttool.CreateTicketRequest;
import com.haust.ailll.entity.SupportTicket;
import com.haust.ailll.entity.User;
import com.haust.ailll.mapper.AdminMapper;
import com.haust.ailll.mapper.SupportTicketMapper;
import com.haust.ailll.mapper.SupportWorkflowMapper;
import com.haust.ailll.util.RedisUtil;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional
public class AdminService {
    private static final Set<String> MANAGED_ROLES = Set.of("USER", "SUPPORT_AGENT", "KNOWLEDGE_ADMIN");
    private final AdminMapper admin;
    private final SupportWorkflowMapper workflow;
    private final AuthService auth;
    private final SupportTicketMapper tickets;
    private final TicketSubmissionService submissions;
    private final RedisUtil redis;
    private final TicketNotificationService notifications;

    public AdminService(AdminMapper admin, SupportWorkflowMapper workflow, AuthService auth,
                        SupportTicketMapper tickets, TicketSubmissionService submissions, RedisUtil redis,
                        TicketNotificationService notifications) {
        this.admin = admin;
        this.workflow = workflow;
        this.auth = auth;
        this.tickets = tickets;
        this.submissions = submissions;
        this.redis = redis;
        this.notifications = notifications;
    }

    public record AccountPage(List<AdminMapper.Account> items, long total) {}

    @Transactional(readOnly = true)
    public AdminMapper.Overview overview(long actor) {
        requireAdmin(actor);
        return admin.overview();
    }

    @Transactional(readOnly = true)
    public AccountPage accounts(long actor, String query, Boolean active, int page, int size) {
        requireAdmin(actor);
        if (page < 1 || size < 1 || size > 100 || (query != null && query.length() > 120)) {
            throw new IllegalArgumentException("搜索或分页参数无效");
        }
        String keyword = query == null || query.isBlank() ? null : query.trim();
        return new AccountPage(admin.accounts(keyword, active, size, ((long) page - 1) * size),
                admin.countAccounts(keyword, active));
    }

    public AdminMapper.Account createAccount(long actor, String username, String password, String email, String role) {
        requireAdmin(actor);
        requireManagedRole(role);
        User account = new User();
        account.setUsername(username.trim());
        account.setPassword(password);
        account.setEmail(email == null || email.isBlank() ? null : email.trim());
        auth.register(account);
        admin.setRole(account.getId(), role);
        return admin.lockAccount(account.getId());
    }

    public AdminMapper.Account changeRole(long actor, long id, String role) {
        requireAdmin(actor);
        requireManagedRole(role);
        AdminMapper.Account account = lockManagedAccount(id);
        if (role.equals(account.role())) return account;
        if (!"SUPPORT_AGENT".equals(role)) requireNoAssignedWork(id);
        admin.setRole(id, role);
        return admin.lockAccount(id);
    }

    public AdminMapper.Account setActive(long actor, long id, boolean active) {
        requireAdmin(actor);
        AdminMapper.Account account = lockManagedAccount(id);
        if (active == (account.disabledAt() == null)) return account;
        if (!active) {
            requireNoAssignedWork(id);
            // The login path locks this same account while issuing a session.
            redis.delete("login:" + id);
        }
        admin.setActive(id, active);
        return admin.lockAccount(id);
    }

    public SupportTicket createTicket(long actor, long owner, UUID key, CreateTicketRequest input) {
        requireAdmin(actor);
        return submissions.create(actor, owner, key, input);
    }

    @Transactional(readOnly = true)
    public List<AdminMapper.Assignee> assignees(long actor, String query) {
        requireAdmin(actor);
        if (query != null && query.length() > 64) throw new IllegalArgumentException("客服搜索条件过长");
        return admin.assignees(query == null || query.isBlank() ? null : query.trim());
    }

    public SupportTicket reassign(long actor, long id, int version, long agent, String reason) {
        requireAdmin(actor);
        AdminMapper.Account target = admin.lockAccount(agent);
        if (target == null || target.disabledAt() != null || !"SUPPORT_AGENT".equals(target.role())) {
            throw new IllegalArgumentException("请选择启用中的客服账号");
        }
        var ticket = tickets.findById(id);
        if (ticket == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到该工单");
        Long previous = ticket.getAssignedTo();
        String status = ticket.getStatus();
        if (previous == null || "CLOSED".equals(status) || ticket.getVersion() != version) {
            throw TicketService.conflict();
        }
        if (previous.equals(agent)) throw new IllegalArgumentException("请选择其他客服");
        if (tickets.advance(id, version, status, status) != 1 || tickets.reassign(id, previous, agent) != 1) {
            throw TicketService.conflict();
        }
        String content = "负责人从 #" + previous + " 改派至 " + target.username() + "（#" + agent + "）\n原因：" + reason.trim();
        var event = workflow.insertTicketEvent(id, actor, "REASSIGNED", status, status, content);
        notifications.publish(event, previous, agent, ticket.getUserId());
        return tickets.findById(id);
    }

    public void deleteTicket(long actor, long id, int version) {
        requireAdmin(actor);
        if (tickets.findById(id) == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到该工单");
        }
        if (tickets.markDeleted(id, actor, version) != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "只能删除当前版本的已关闭工单，请刷新详情");
        }
        workflow.insertTicketEvent(id, actor, "DELETED", "CLOSED", "CLOSED", "管理员删除已关闭工单");
    }

    private void requireAdmin(long actor) {
        if (!"ADMIN".equals(workflow.findRole(actor))) throw new SecurityException("此操作需要管理员权限");
    }

    private AdminMapper.Account lockManagedAccount(long id) {
        AdminMapper.Account account = admin.lockAccount(id);
        if (account == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "账号不存在");
        if ("ADMIN".equals(account.role())) throw new SecurityException("管理员账号受保护");
        return account;
    }

    private static void requireManagedRole(String role) {
        if (!MANAGED_ROLES.contains(role)) throw new IllegalArgumentException("请选择可分配的角色");
    }

    private void requireNoAssignedWork(long id) {
        if (admin.findAssignedUnclosedTicket(id) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该账号仍负责未关闭的工单");
        }
    }
}
