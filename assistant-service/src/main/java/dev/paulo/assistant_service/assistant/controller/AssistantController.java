package dev.paulo.assistant_service.assistant.controller;

import dev.paulo.assistant_service.assistant.dto.AssistantRequest;
import dev.paulo.assistant_service.assistant.dto.AssistantResponse;
import dev.paulo.assistant_service.assistant.service.AssistantService;
import dev.paulo.assistant_service.assistant.tool.ToolContext;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/assistant")
public class AssistantController {

    private final AssistantService assistantService;

    public AssistantController(AssistantService assistantService) {
        this.assistantService = assistantService;
    }

    @PostMapping("/messages")
    public AssistantResponse ask(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody AssistantRequest request) {
        ToolContext context = new ToolContext(jwt.getTokenValue());
        return new AssistantResponse(assistantService.answer(request.question(), context));
    }
}
