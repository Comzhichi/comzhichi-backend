package com.comzhichi.backend.agent;

import com.comzhichi.dto.response.ChatResponse;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
public class AgentService {

    private final ChatClient chatClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    // conversationId = email del usuario (del JWT): cada usuario tiene su propia memoria
    public ChatResponse chat(String conversationId, String message) {
        try {
            var result = chatClient.prompt()
                    .user(message)
                    .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, conversationId))
                    .call();
            String raw = result.content();
            if (raw == null) {
                return new ChatResponse("No se obtuvo respuesta del asistente.", null, null);
            }
            String cleaned = raw.trim();
            // quitar cercas de markdown si la IA las incluyó
            cleaned = cleaned.replaceAll("(?s)```(?:json)?", "").replace("```", "").trim();
            if (cleaned.isEmpty()) {
                return new ChatResponse("No se obtuvo respuesta del asistente.", null, null);
            }
            try {
                return objectMapper.readValue(cleaned, ChatResponse.class);
            } catch (Exception parseEx) {
                // fallback: devolver el texto crudo como mensaje
                return new ChatResponse(cleaned, null, null);
            }
        } catch (Exception ex) {
            return new ChatResponse(
                    "Ocurrió un error al consultar el asistente. Intenta de nuevo en unos segundos.",
                    null,
                    null);
        }
    }

    @PostConstruct
    void logKey() {
        System.out.println(">>> AI_API_KEY starts with: " +
                (apiKey != null && apiKey.length() > 10 ? apiKey.substring(0, 10) : "EMPTY/NULL"));
    }

    @Value("${spring.ai.openai.api-key}")
    private String apiKey;
}