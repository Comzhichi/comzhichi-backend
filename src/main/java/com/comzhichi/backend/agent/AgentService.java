package com.comzhichi.backend.agent;

import com.comzhichi.dto.response.ChatHistoryPage;
import com.comzhichi.dto.response.ChatResponse;
import com.comzhichi.model.AgentMessage;
import com.comzhichi.repository.AgentMessageRepository;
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
import java.util.List;

@Service
@RequiredArgsConstructor
public class AgentService {

    private final ChatClient chatClient;
    private final AgentMessageRepository agentMessageRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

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
                try {
                    response = objectMapper.readValue(cleaned, ChatResponse.class);
                } catch (Exception parseEx) {
                    System.err.println(">>> JSON parse error: " + parseEx.getMessage());
                    response = new ChatResponse(cleaned, null, null);
                }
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
