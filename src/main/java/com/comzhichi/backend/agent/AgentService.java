package com.comzhichi.backend.agent;

import com.comzhichi.dto.response.ChatHistoryPage;
import com.comzhichi.dto.response.ChatResponse;
import com.comzhichi.model.AgentMessage;
import com.comzhichi.repository.AgentMessageRepository;
import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class AgentService {

    private final ChatClient chatClient;
    private final AgentMessageRepository agentMessageRepository;
    private final ObjectMapper objectMapper = new ObjectMapper()
            .configure(JsonReadFeature.ALLOW_UNESCAPED_CONTROL_CHARS.mappedFeature(), true);

    // conversationId = email del usuario (del JWT): cada usuario tiene su propia memoria
    public ChatResponse chat(String conversationId, String message) {
        saveMessage(conversationId, "user", message);
        try {
            var result = chatClient.prompt()
                    .user(message)
                    .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, conversationId))
                    .call();
            String raw = result.content();
            System.out.println(">>> RAW AI RESPONSE: " + raw);
            String cleaned = raw == null ? "" : raw.trim();
            cleaned = cleaned.replaceAll("(?s)```(?:json)?", "").replace("```", "").trim();
            ChatResponse response;
            if (cleaned.isEmpty()) {
                response = new ChatResponse("No se obtuvo respuesta del asistente.", null, null);
            } else {
                response = parseResponse(cleaned);
            }
            saveMessage(conversationId, "assistant", response.message());
            return response;
        } catch (Exception ex) {
            System.err.println(">>> Agent chat error: " + ex);
            ChatResponse fallback = new ChatResponse(
                    "Ocurrió un error al consultar el asistente. Intenta de nuevo en unos segundos.",
                    null,
                    null,
                    List.of("Intentar de nuevo"));
            saveMessage(conversationId, "assistant", fallback.message());
            return fallback;
        }
    }

    private ChatResponse parseResponse(String text) {
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        String json = start >= 0 && end > start ? text.substring(start, end + 1) : text;
        try {
            JsonNode node = objectMapper.readTree(json);
            if (!node.isObject()) {
                return new ChatResponse(text, null, null, List.of());
            }
            if (!node.has("message")) {
                System.err.println(">>> JSON sin campo message: " + json);
                return fallbackResponse();
            }
            String message = node.path("message").asText();
            String action = node.hasNonNull("action") ? node.get("action").asText() : null;
            List<String> suggestions = node.path("suggestions").isArray()
                    ? objectMapper.convertValue(node.path("suggestions"), new TypeReference<List<String>>() {})
                    : List.of();
            Object data = node.hasNonNull("data") ? objectMapper.convertValue(node.get("data"), Object.class) : null;
            if (data == null) {
                Map<String, Object> extra = new LinkedHashMap<>();
                Iterator<String> names = node.fieldNames();
                while (names.hasNext()) {
                    String name = names.next();
                    if (!List.of("message", "data", "action", "suggestions").contains(name)) {
                        extra.put(name, objectMapper.convertValue(node.get(name), Object.class));
                    }
                }
                data = extra.isEmpty() ? null : extra;
            }
            return new ChatResponse(message, data, action, suggestions);
        } catch (Exception ex) {
            System.err.println(">>> JSON parse error: " + ex.getMessage());
            if (start >= 0) {
                return fallbackResponse();
            }
            return new ChatResponse(text, null, null, List.of());
        }
    }

    private ChatResponse fallbackResponse() {
        return new ChatResponse(
                "No pude procesar la respuesta del asistente. Intenta de nuevo.",
                null,
                null,
                List.of("Intentar de nuevo"));
    }

    public ChatHistoryPage history(String conversationId, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        Page<AgentMessage> result = agentMessageRepository.findByConversationIdOrderByCreatedAtDesc(
                conversationId, PageRequest.of(safePage, safeSize));
        return new ChatHistoryPage(
                result.getContent(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages(),
                result.hasNext());
    }

    private void saveMessage(String conversationId, String role, String content) {
        if (content == null || content.isBlank()) {
            return;
        }
        AgentMessage msg = new AgentMessage();
        msg.setConversationId(conversationId);
        msg.setRole(role);
        msg.setContent(content);
        msg.setCreatedAt(LocalDateTime.now());
        agentMessageRepository.save(msg);
    }

    @PostConstruct
    void logKey() {
        System.out.println(">>> AI_API_KEY starts with: " +
                (apiKey != null && apiKey.length() > 10 ? apiKey.substring(0, 10) : "EMPTY/NULL"));
    }

    @Value("${spring.ai.openai.api-key}")
    private String apiKey;
}
