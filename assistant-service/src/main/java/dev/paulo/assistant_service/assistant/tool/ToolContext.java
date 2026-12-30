package dev.paulo.assistant_service.assistant.tool;

public record ToolContext(String token) {

    public ToolContext {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("token must not be blank");
        }
    }

    public String bearer() {
        return "Bearer " + token;
    }

    @Override
    public String toString() {
        return "ToolContext[token=***]";
    }
}
