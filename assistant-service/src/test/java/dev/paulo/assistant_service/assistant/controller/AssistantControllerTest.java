package dev.paulo.assistant_service.assistant.controller;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.paulo.assistant_service.assistant.exception.ToolLoopLimitExceededException;
import dev.paulo.assistant_service.assistant.service.AssistantService;
import dev.paulo.assistant_service.assistant.tool.ToolContext;
import dev.paulo.assistant_service.llm.exception.LlmException;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest(properties = "jwt.public-key=classpath:test-keys/public.pem")
@AutoConfigureMockMvc
class AssistantControllerTest {

    private static final String PATH = "/assistant/messages";
    private static final String TOKEN = "eyJ.secret.u1";
    private static final String QUESTION = "onde está a minha encomenda?";
    private static final String ANSWER = "A sua encomenda a1 está paga.";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AssistantService assistantService;

    @Test
    void ask_validQuestion_returnsAnswerAndPassesToken() throws Exception {
        when(assistantService.answer(QUESTION, new ToolContext(TOKEN))).thenReturn(ANSWER);

        ask(body(QUESTION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer").value(ANSWER));

        verify(assistantService).answer(QUESTION, new ToolContext(TOKEN));
    }

    @Test
    void ask_questionAtSizeLimit_returnsAnswer() throws Exception {
        String question = "a".repeat(500);
        when(assistantService.answer(question, new ToolContext(TOKEN))).thenReturn(ANSWER);

        ask(body(question))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer").value(ANSWER));
    }

    @Test
    void ask_withoutToken_returns401() throws Exception {
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body(QUESTION)))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(assistantService);
    }

    @ParameterizedTest
    @MethodSource("invalidBodies")
    void ask_invalidQuestion_returns400(String body) throws Exception {
        ask(body).andExpect(status().isBadRequest());

        verifyNoInteractions(assistantService);
    }

    @Test
    void ask_llmFails_returns502WithoutInternalMessage() throws Exception {
        when(assistantService.answer(anyString(), any())).thenThrow(new LlmException("Anthropic returned 529"));

        ask(body(QUESTION))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.title").value("Assistant unavailable"))
                .andExpect(jsonPath("$.detail").doesNotExist())
                .andExpect(content().string(not(containsString("529"))));
    }

    @Test
    void ask_toolLoopLimitExceeded_returns500WithoutInternalMessage() throws Exception {
        when(assistantService.answer(anyString(), any())).thenThrow(new ToolLoopLimitExceededException(5));

        ask(body(QUESTION))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.title").value("Assistant could not answer"))
                .andExpect(jsonPath("$.detail").doesNotExist())
                .andExpect(content().string(not(containsString("iterations"))));
    }

    static Stream<String> invalidBodies() {
        return Stream.of(body(""), body("   "), "{ \"question\": null }", "{}", body("a".repeat(501)));
    }

    private ResultActions ask(String body) throws Exception {
        return mockMvc.perform(post(PATH)
                .with(jwt().jwt(token -> token.tokenValue(TOKEN)))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static String body(String question) {
        return """
                { "question": "%s" }
                """.formatted(question);
    }
}
