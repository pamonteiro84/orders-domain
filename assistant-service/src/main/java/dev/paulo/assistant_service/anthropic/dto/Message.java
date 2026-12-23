package dev.paulo.assistant_service.anthropic.dto;

import java.util.List;

public record Message(String role, List<ContentBlock> content) {}
