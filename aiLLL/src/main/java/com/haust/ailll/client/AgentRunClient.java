package com.haust.ailll.client;

import com.haust.ailll.config.RagConfig;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.UUID;

@Component
public class AgentRunClient {
    private static final String RUNS = "/api/agent/runs";
    private final RestClient agent;

    public AgentRunClient(RagConfig rag) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(10));
        agent = RestClient.builder().baseUrl(rag.getBaseUrl()).requestFactory(factory).build();
    }

    public ResponseEntity<byte[]> start(String authorization, Object input) {
        return forward(agent.post().uri(RUNS).contentType(MediaType.APPLICATION_JSON).body(input), authorization);
    }

    public ResponseEntity<byte[]> read(String authorization, UUID runId) {
        return forward(agent.get().uri(RUNS + "/{id}", runId), authorization);
    }

    public ResponseEntity<byte[]> decide(String authorization, UUID runId, UUID approvalId, Object decision) {
        return forward(agent.post().uri(RUNS + "/{id}/approvals/{approval}", runId, approvalId)
                .contentType(MediaType.APPLICATION_JSON).body(decision), authorization);
    }

    private ResponseEntity<byte[]> forward(RestClient.RequestHeadersSpec<?> request, String authorization) {
        try {
            return request.header(HttpHeaders.AUTHORIZATION, authorization).exchange((ignored, response) ->
                    ResponseEntity.status(response.getStatusCode()).contentType(MediaType.APPLICATION_JSON)
                            .body(response.getBody().readAllBytes()));
        } catch (ResourceAccessException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "问答服务暂时无法连接，请稍后重试");
        }
    }
}
