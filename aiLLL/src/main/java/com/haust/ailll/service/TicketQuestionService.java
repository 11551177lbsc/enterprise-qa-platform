package com.haust.ailll.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haust.ailll.client.AgentRunClient;
import com.haust.ailll.dto.agenttool.CreateTicketRequest;
import com.haust.ailll.entity.SupportTicket;
import com.haust.ailll.entity.SupportTicketEvent;
import com.haust.ailll.mapper.TicketQuestionMapper;
import com.haust.ailll.mapper.UserMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class TicketQuestionService {
    private static final Set<String> PRIORITIES = Set.of("LOW", "MEDIUM", "HIGH", "URGENT");
    private static final Set<String> CATEGORIES = Set.of("DEVICE", "ACCOUNT", "ORDER", "BILLING", "SAFETY", "OTHER");
    private static final TypeReference<List<Reference>> REFERENCES = new TypeReference<>() {};
    private final TicketQuestionMapper links;
    private final TicketService tickets;
    private final UserMapper users;
    private final AgentRunClient agent;
    private final ObjectMapper json;
    private final TransactionTemplate write;

    public TicketQuestionService(TicketQuestionMapper links, TicketService tickets, UserMapper users,
                                 AgentRunClient agent, ObjectMapper json, PlatformTransactionManager manager) {
        this.links = links;
        this.tickets = tickets;
        this.users = users;
        this.agent = agent;
        this.json = json;
        this.write = new TransactionTemplate(manager);
    }

    public record Reference(String chunkId, String source, String excerpt) {}
    public record Draft(String title, String description, String priority, String category, String productModel) {}
    public record Preview(TicketQuestionMapper.Link link, String question, Draft draft, List<Reference> references,
                          String aiAdvice, Origin snapshot) {}
    public record Origin(String runId, String question, String attemptedSteps, List<Reference> references,
                         String aiAdvice, String unresolvedPoints) {}
    public record Handoff(String attemptedSteps, String unresolvedPoints, boolean attachReferences, boolean attachAiAdvice) {}
    public record Detail(SupportTicket ticket, List<SupportTicketEvent> events, Origin origin) {}

    public List<TicketQuestionMapper.Link> recent(long actor) {
        return links.recentLinks(actor);
    }

    public Preview preview(long actor, UUID runId, String authorization) {
        var link = links.findLink(actor, runId.toString());
        if (link != null) {
            Origin snapshot = link.deletedAt() == null ? originOf(link.ticketId()) : null;
            return new Preview(link, null, null, List.of(), null, snapshot);
        }
        return fromAgent(actor, runId, authorization);
    }

    @Transactional(readOnly = true)
    public Detail detail(long actor, long ticketId) {
        var detail = tickets.detail(actor, ticketId);
        return new Detail(detail.ticket(), detail.events(), originOf(ticketId));
    }

    private Origin originOf(long ticketId) {
        var source = links.findSource(ticketId);
        if (source == null) return null;
        try {
            return new Origin(source.runId(), source.question(), source.attemptedSteps(),
                    json.readValue(source.referencesJson(), REFERENCES), source.aiAdvice(), source.unresolvedPoints());
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("工单参考资料解析失败", ex);
        }
    }

    public TicketQuestionMapper.Link submit(long actor, UUID runId, String authorization, CreateTicketRequest input,
                                           Handoff handoff) {
        String id = runId.toString();
        var existing = links.findLink(actor, id);
        if (existing != null) return requireVisible(existing);

        // Resolve the source before opening a database transaction. The client supplies only confirmed form fields.
        var source = fromAgent(actor, runId, authorization);
        String references = encode(handoff.attachReferences() ? source.references() : List.of());
        String steps = optionalText(handoff.attemptedSteps());
        String unresolvedPoints = optionalText(handoff.unresolvedPoints());
        String aiAdvice = handoff.attachAiAdvice() ? optionalText(source.aiAdvice()) : null;
        var manual = new CreateTicketRequest(input.title(), input.description(), input.priority(),
                input.category(), input.productModel(), null, null);
        try {
            return write.execute(transaction -> {
                if (users.lockActive(actor) == null) {
                    throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "账号已停用");
                }
                var link = links.findLink(actor, id);
                if (link != null) return requireVisible(link);
                var ticket = tickets.create(actor, manual);
                links.insert(id, ticket.getId(), source.question(), steps, references, aiAdvice, unresolvedPoints);
                return new TicketQuestionMapper.Link(id, ticket.getId(), ticket.getTitle(), ticket.getStatus(), null);
            });
        } catch (DuplicateKeyException conflict) {
            // MySQL rolled back the ticket and its history along with the duplicate run association.
            var link = links.findLink(actor, id);
            if (link != null) return requireVisible(link);
            throw conflict;
        }
    }

    private Preview fromAgent(long actor, UUID runId, String authorization) {
        var response = agent.read(authorization, runId);
        if (response.getStatusCode().value() == 404) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "问答不存在或已过期，可直接手动提单");
        }
        if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "暂时无法读取这次问答");
        }
        try {
            JsonNode run = json.readTree(response.getBody());
            if (run.path("userId").asLong(-1) != actor || !runId.toString().equals(run.path("runId").asText())) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到这次问答");
            }
            String question = trim(run.path("input").asText(), 4000);
            JsonNode resolution = run.path("resolution");
            if (!"completed".equals(run.path("status").asText()) || question.isEmpty()
                    || "action_completed".equals(resolution.path("outcome").asText())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "这次问答还不能转人工，请在问答结束后重试");
            }
            JsonNode suggested = resolution.path("ticketDraft");
            String title = trim(suggested.path("title").asText(""), 120);
            String description = trim(suggested.path("description").asText(""), 4000);
            String priority = suggested.path("priority").asText("");
            String category = suggested.path("category").asText("");
            var draft = new Draft(title.isEmpty() ? trim(question, 120) : title,
                    description.isEmpty() ? question : description, PRIORITIES.contains(priority) ? priority : "MEDIUM",
                    CATEGORIES.contains(category) ? category : "DEVICE", trim(suggested.path("productModel").asText(""), 120));
            List<Reference> references = new ArrayList<>();
            for (JsonNode item : run.path("citations")) {
                if (references.size() == 10) break;
                references.add(new Reference(trim(item.path("chunkId").asText(""), 120),
                        trim(item.path("source").asText(""), 255), trim(item.path("excerpt").asText(""), 1000)));
            }
            String aiAdvice = optionalText(trim(run.path("answer").asText(""), 4000));
            return new Preview(null, question, draft, references, aiAdvice, null);
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "问答资料格式无效", ex);
        }
    }

    private static TicketQuestionMapper.Link requireVisible(TicketQuestionMapper.Link link) {
        if (link.deletedAt() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "这次问答关联的工单已删除，如有需要请手动提单");
        }
        return link;
    }

    private String encode(List<Reference> references) {
        try {
            return json.writeValueAsString(references);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("工单参考资料保存失败", ex);
        }
    }

    private static String trim(String text, int limit) {
        text = text.strip();
        if (text.length() <= limit) return text;
        int end = Character.isHighSurrogate(text.charAt(limit - 1)) ? limit - 1 : limit;
        return text.substring(0, end).stripTrailing();
    }

    private static String optionalText(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
