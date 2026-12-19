package com.haust.ailll.controller;

import com.haust.ailll.dto.agenttool.CreateTicketRequest;
import com.haust.ailll.service.TicketQuestionService;
import com.haust.ailll.service.TicketSubmissionService;
import com.haust.ailll.service.TicketService;
import com.haust.ailll.util.ResultUtil;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/support")
public class TicketController {
    private final TicketService tickets;
    private final TicketQuestionService questions;
    private final TicketSubmissionService submissions;

    public TicketController(TicketService tickets, TicketQuestionService questions, TicketSubmissionService submissions) {
        this.tickets = tickets;
        this.questions = questions;
        this.submissions = submissions;
    }

    public record Action(@NotNull @Min(0) Integer version, @Size(max = 1000) String content) {}
    public record PriorityChange(@NotNull @Min(0) Integer version,
                                 @NotNull @Pattern(regexp = "LOW|MEDIUM|HIGH|URGENT") String priority) {}
    public record QuestionTicket(@NotNull @Valid CreateTicketRequest ticket, @Size(max = 2000) String attemptedSteps,
                                 @Size(max = 1000) String unresolvedPoints, boolean attachReferences,
                                 boolean attachAiAdvice) {}

    @PostMapping("/tickets")
    public ResultUtil create(@RequestAttribute("authenticatedUserId") long actor,
                             @RequestHeader(value = "Idempotency-Key", required = false) UUID key,
                             @Valid @RequestBody CreateTicketRequest input) {
        return ResultUtil.success(submissions.create(actor, actor, key, input));
    }

    @GetMapping("/tickets")
    public ResultUtil list(@RequestAttribute("authenticatedUserId") long actor,
                           @RequestParam(defaultValue = "false") boolean queue,
                           @RequestParam(required = false) String scope,
                           @RequestParam(required = false) String status,
                           @RequestParam(required = false) String sla,
                           @RequestParam(defaultValue = "1") int page,
                           @RequestParam(defaultValue = "20") int size) {
        String selected = scope == null ? (queue ? "all" : "submitted") : scope;
        return ResultUtil.success(tickets.list(actor, selected, status, sla, page, size));
    }

    @GetMapping("/tickets/{id}")
    public ResultUtil detail(@RequestAttribute("authenticatedUserId") long actor, @PathVariable long id) {
        return ResultUtil.success(questions.detail(actor, id));
    }

    @GetMapping("/tickets/by-question")
    public ResultUtil linkedQuestions(@RequestAttribute("authenticatedUserId") long actor) {
        return ResultUtil.success(questions.recent(actor));
    }

    @GetMapping("/tickets/by-question/{runId}")
    public ResultUtil questionDraft(@RequestAttribute("authenticatedUserId") long actor, @PathVariable UUID runId,
                                    @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return ResultUtil.success(questions.preview(actor, runId, authorization));
    }

    @PostMapping("/tickets/by-question/{runId}")
    public ResultUtil submitQuestion(@RequestAttribute("authenticatedUserId") long actor, @PathVariable UUID runId,
                                      @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
                                      @Valid @RequestBody QuestionTicket input) {
        var handoff = new TicketQuestionService.Handoff(input.attemptedSteps(), input.unresolvedPoints(),
                input.attachReferences(), input.attachAiAdvice());
        return ResultUtil.success(questions.submit(actor, runId, authorization, input.ticket(), handoff));
    }

    @PostMapping("/tickets/{id}/{action}")
    public ResultUtil act(@RequestAttribute("authenticatedUserId") long actor, @PathVariable long id,
                          @PathVariable String action, @Valid @RequestBody Action input) {
        return ResultUtil.success(tickets.act(actor, id, action, input.version(), input.content()));
    }

    @PostMapping("/tickets/{id}/priority")
    public ResultUtil changePriority(@RequestAttribute("authenticatedUserId") long actor, @PathVariable long id,
                                     @Valid @RequestBody PriorityChange input) {
        return ResultUtil.success(tickets.changePriority(actor, id, input.version(), input.priority()));
    }
}
