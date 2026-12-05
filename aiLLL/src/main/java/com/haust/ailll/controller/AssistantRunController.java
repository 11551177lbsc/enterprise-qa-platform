package com.haust.ailll.controller;

import com.haust.ailll.client.AgentRunClient;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** Same-origin access to the Agent when Spring Boot serves the Vue workbench directly. */
@RestController
@RequestMapping("/api/agent/runs")
public class AssistantRunController {
    private final AgentRunClient agent;

    public AssistantRunController(AgentRunClient agent) {
        this.agent = agent;
    }

    public record Question(@NotBlank @Size(max = 4000) String message) {}
    public record Decision(@NotNull Boolean approved) {}

    @PostMapping
    public ResponseEntity<byte[]> ask(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
                                      @Valid @RequestBody Question question) {
        return agent.start(authorization, question);
    }

    @GetMapping("/{id}")
    public ResponseEntity<byte[]> read(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorization, @PathVariable UUID id) {
        return agent.read(authorization, id);
    }

    @PostMapping("/{id}/approvals/{approvalId}")
    public ResponseEntity<byte[]> decide(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
                                         @PathVariable UUID id, @PathVariable UUID approvalId,
                                         @Valid @RequestBody Decision decision) {
        return agent.decide(authorization, id, approvalId, decision);
    }
}
