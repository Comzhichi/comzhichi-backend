package com.comzhichi.dto.response;

import java.util.List;

public record ChatResponse(
        String message,
        Object data,
        String action,
        List<String> suggestions
) {
    public ChatResponse(String message, Object data, String action) {
        this(message, data, action, List.of());
    }
}
