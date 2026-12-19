package com.haust.ailll.service;

import com.haust.ailll.mapper.AgentToolExecutionMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AgentExecutionAuditService {

    private final AgentToolExecutionMapper mapper;

    public AgentExecutionAuditService(AgentToolExecutionMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void reserve(String invocationId, Long userId, String toolName, String digest) {
        mapper.reserve(invocationId, userId, toolName, digest);
    }
}
