package com.comzhichi.backend.agent;

import com.comzhichi.dto.request.ChatRequest;
import com.comzhichi.dto.response.ChatResponse;
import com.comzhichi.model.AgentMessage;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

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
    public List<AgentMessage> history(Authentication auth) {
        return agentService.history(auth.getName());
    }
}
