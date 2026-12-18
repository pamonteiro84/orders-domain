package dev.paulo.assistant_service.anthropic.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "anthropic")
public record AnthropicProperties(String apiKey, String baseUrl, String version, String model, int maxTokens) {}
