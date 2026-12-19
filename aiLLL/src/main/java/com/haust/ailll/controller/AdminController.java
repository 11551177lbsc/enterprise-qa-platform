package com.haust.ailll.controller;

import com.haust.ailll.dto.agenttool.CreateTicketRequest;
import com.haust.ailll.service.AdminService;
import com.haust.ailll.util.ResultUtil;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/support/admin")
public class AdminController {
    private final AdminService admin;

    public AdminController(AdminService admin) {
        this.admin = admin;
    }

    public record NewAccount(@NotBlank @Size(max = 64) String username,
                             @NotBlank @Size(min = 6, max = 72) String password,
                             @Email @Size(max = 255) String email, @NotBlank String role) {}
    public record RoleChange(@NotBlank String role) {}
    public record AccountState(@NotNull Boolean active) {}
    public record NewTicket(@NotNull @Positive Long userId, @NotNull @Valid CreateTicketRequest ticket) {}
    public record DeleteTicket(@NotNull @Min(0) Integer version) {}
    public record ReassignTicket(@NotNull @Min(0) Integer version, @NotNull @Positive Long assigneeId,
                                 @NotBlank @Size(max = 500) String reason) {}

    @GetMapping("/overview")
    public ResultUtil overview(@RequestAttribute("authenticatedUserId") long actor) {
        return ResultUtil.success(admin.overview(actor));
    }

    @GetMapping("/accounts")
    public ResultUtil accounts(@RequestAttribute("authenticatedUserId") long actor,
                                @RequestParam(required = false) String q,
                                @RequestParam(required = false) Boolean active,
                                @RequestParam(defaultValue = "1") int page,
                                @RequestParam(defaultValue = "20") int size) {
        return ResultUtil.success(admin.accounts(actor, q, active, page, size));
    }

    @PostMapping("/accounts")
    public ResultUtil createAccount(@RequestAttribute("authenticatedUserId") long actor,
                                     @Valid @RequestBody NewAccount input) {
        return ResultUtil.success(admin.createAccount(actor, input.username(), input.password(), input.email(), input.role()));
    }

    @PatchMapping("/accounts/{id}/role")
    public ResultUtil role(@RequestAttribute("authenticatedUserId") long actor, @PathVariable long id,
                           @Valid @RequestBody RoleChange input) {
        return ResultUtil.success(admin.changeRole(actor, id, input.role()));
    }

    @PatchMapping("/accounts/{id}/state")
    public ResultUtil state(@RequestAttribute("authenticatedUserId") long actor, @PathVariable long id,
                            @Valid @RequestBody AccountState input) {
        return ResultUtil.success(admin.setActive(actor, id, input.active()));
    }

    @PostMapping("/tickets")
    public ResultUtil createTicket(@RequestAttribute("authenticatedUserId") long actor,
                                    @RequestHeader(value = "Idempotency-Key", required = false) UUID key,
                                    @Valid @RequestBody NewTicket input) {
        return ResultUtil.success(admin.createTicket(actor, input.userId(), key, input.ticket()));
    }

    @GetMapping("/assignees")
    public ResultUtil assignees(@RequestAttribute("authenticatedUserId") long actor,
                                @RequestParam(required = false) String q) {
        return ResultUtil.success(admin.assignees(actor, q));
    }

    @PatchMapping("/tickets/{id}/assignee")
    public ResultUtil reassign(@RequestAttribute("authenticatedUserId") long actor, @PathVariable long id,
                                @Valid @RequestBody ReassignTicket input) {
        return ResultUtil.success(admin.reassign(actor, id, input.version(), input.assigneeId(), input.reason()));
    }

    @DeleteMapping("/tickets/{id}")
    public ResultUtil deleteTicket(@RequestAttribute("authenticatedUserId") long actor, @PathVariable long id,
                                    @Valid @RequestBody DeleteTicket input) {
        admin.deleteTicket(actor, id, input.version());
        return ResultUtil.success(null);
    }
}
