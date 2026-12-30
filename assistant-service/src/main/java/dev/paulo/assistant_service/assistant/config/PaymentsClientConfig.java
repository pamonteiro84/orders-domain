package dev.paulo.assistant_service.assistant.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration
@EnableConfigurationProperties(PaymentsProperties.class)
public class PaymentsClientConfig {

    @Bean
    RestClient paymentsRestClient(RestClient.Builder builder, PaymentsProperties properties) {
        return builder.baseUrl(properties.baseUrl()).build();
    }
}
