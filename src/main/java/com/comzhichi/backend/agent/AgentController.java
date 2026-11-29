package com.comzhichi.backend.agent;

import com.comzhichi.dto.request.ChatRequest;
import com.comzhichi.dto.response.ChatHistoryPage;
import com.comzhichi.dto.response.ChatResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/agent")
@RequiredArgsConstructor
public class AgentController {

    private final AgentService agentService;

    @PostMapping("/chat")
    public ChatResponse chat(@Valid @RequestBody ChatRequest request,
                             Authentication auth) {
        return agentService.chat(auth.getName(), request.message());
    }

    @GetMapping("/history")
    public ChatHistoryPage history(Authentication auth,
                                   @RequestParam(defaultValue = "0") int page,
                                   @RequestParam(defaultValue = "20") int size) {
        return agentService.history(auth.getName(), page, size);
    }
}
