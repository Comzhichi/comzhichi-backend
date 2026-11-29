package com.comzhichi.dto.response;

import com.comzhichi.model.AgentMessage;

import java.util.List;

public record ChatHistoryPage(
        List<AgentMessage> messages,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean hasNext
) {}
