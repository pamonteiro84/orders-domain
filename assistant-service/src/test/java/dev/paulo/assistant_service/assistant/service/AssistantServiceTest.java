package dev.paulo.assistant_service.assistant.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.paulo.assistant_service.assistant.exception.ToolLoopLimitExceededException;
import dev.paulo.assistant_service.assistant.tool.Tool;
import dev.paulo.assistant_service.assistant.tool.ToolContext;
import dev.paulo.assistant_service.llm.client.LlmClient;
import dev.paulo.assistant_service.llm.dto.LlmContent;
import dev.paulo.assistant_service.llm.dto.LlmMessage;
import dev.paulo.assistant_service.llm.dto.LlmMessage.Role;
import dev.paulo.assistant_service.llm.dto.LlmReply;
import dev.paulo.assistant_service.llm.dto.LlmReply.StopReason;
import dev.paulo.assistant_service.llm.dto.LlmToolDefinition;
import dev.paulo.assistant_service.llm.exception.LlmException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.ResourceAccessException;

@ExtendWith(MockitoExtension.class)
class AssistantServiceTest {

    private static final ToolContext CONTEXT = new ToolContext("token-u1");
    private static final String QUESTION = "quais são as minhas encomendas?";
    private static final String ANSWER = "Tens 1 encomenda pendente, a a1.";
    private static final String ORDERS_JSON = "[{\"id\":\"a1\",\"status\":\"PENDING\"}]";
    private static final LlmToolDefinition ORDERS_DEFINITION =
            new LlmToolDefinition("get_my_orders", "Returns the orders", Map.of("type", "object"));
    private static final LlmToolDefinition ORDER_DEFINITION =
            new LlmToolDefinition("get_my_order", "Returns one order", Map.of("type", "object"));
    private static final LlmContent.ToolCall ORDERS_CALL = new LlmContent.ToolCall("tu_1", "get_my_orders", Map.of());
    private static final LlmMessage QUESTION_MESSAGE =
            new LlmMessage(Role.USER, List.of(new LlmContent.Text(QUESTION)));

    @Mock
    private LlmClient llmClient;

    @Mock
    private Tool ordersTool;

    @Mock
    private Tool orderTool;

    @Captor
    private ArgumentCaptor<List<LlmMessage>> messagesCaptor;

    @Test
    void answer_endTurn_returnsTextAndRunsNoTool() {
        AssistantService service = withOrdersTool();
        when(llmClient.chat(anyList(), anyList())).thenReturn(endTurn(ANSWER));

        String answer = service.answer(QUESTION, CONTEXT);

        assertThat(answer).isEqualTo(ANSWER);
        verify(llmClient).chat(messagesCaptor.capture(), anyList());
        assertThat(messagesCaptor.getValue()).containsExactly(QUESTION_MESSAGE);
        verify(ordersTool, never()).execute(any(), any());
    }

    @Test
    void answer_toolUseThenEndTurn_runsToolWithInputAndContext() {
        AssistantService service = withOrdersTool();
        Map<String, Object> input = Map.of("status", "PENDING");
        when(llmClient.chat(anyList(), anyList()))
                .thenReturn(toolUse(new LlmContent.ToolCall("tu_1", "get_my_orders", input)), endTurn(ANSWER));
        when(ordersTool.execute(input, CONTEXT)).thenReturn(ORDERS_JSON);

        String answer = service.answer(QUESTION, CONTEXT);

        assertThat(answer).isEqualTo(ANSWER);
        verify(ordersTool).execute(input, CONTEXT);
    }

    @Test
    void answer_toolUse_sendsToolCallAndResultWithSameIdInNextRequest() {
        AssistantService service = withOrdersTool();
        when(llmClient.chat(anyList(), anyList())).thenReturn(toolUse(ORDERS_CALL), endTurn(ANSWER));
        when(ordersTool.execute(Map.of(), CONTEXT)).thenReturn(ORDERS_JSON);

        service.answer(QUESTION, CONTEXT);

        verify(llmClient, times(2)).chat(messagesCaptor.capture(), anyList());
        List<List<LlmMessage>> requests = messagesCaptor.getAllValues();
        assertThat(requests.get(0)).containsExactly(QUESTION_MESSAGE);
        assertThat(requests.get(1))
                .containsExactly(
                        QUESTION_MESSAGE,
                        new LlmMessage(Role.ASSISTANT, List.of(ORDERS_CALL)),
                        new LlmMessage(Role.USER, List.of(new LlmContent.ToolResult("tu_1", ORDERS_JSON, false))));
    }

    @Test
    void answer_multipleToolCalls_sendsAllResultsInOneUserMessage() {
        AssistantService service = withBothTools();
        LlmContent.ToolCall orderCall = new LlmContent.ToolCall("tu_2", "get_my_order", Map.of("orderId", "a1"));
        when(llmClient.chat(anyList(), anyList())).thenReturn(toolUse(ORDERS_CALL, orderCall), endTurn(ANSWER));
        when(ordersTool.execute(Map.of(), CONTEXT)).thenReturn(ORDERS_JSON);
        when(orderTool.execute(Map.of("orderId", "a1"), CONTEXT)).thenReturn("{\"id\":\"a1\"}");

        service.answer(QUESTION, CONTEXT);

        verify(llmClient, times(2)).chat(messagesCaptor.capture(), anyList());
        assertThat(messagesCaptor.getAllValues().get(1).getLast())
                .isEqualTo(new LlmMessage(
                        Role.USER,
                        List.of(
                                new LlmContent.ToolResult("tu_1", ORDERS_JSON, false),
                                new LlmContent.ToolResult("tu_2", "{\"id\":\"a1\"}", false))));
    }

    @Test
    void answer_textAndToolCall_runsOnlyToolCallAndKeepsTextInHistory() {
        AssistantService service = withOrdersTool();
        LlmContent.Text preamble = new LlmContent.Text("Vou ver as tuas encomendas.");
        when(llmClient.chat(anyList(), anyList())).thenReturn(toolUse(preamble, ORDERS_CALL), endTurn(ANSWER));
        when(ordersTool.execute(Map.of(), CONTEXT)).thenReturn(ORDERS_JSON);

        String answer = service.answer(QUESTION, CONTEXT);

        assertThat(answer).isEqualTo(ANSWER);
        verify(ordersTool, times(1)).execute(Map.of(), CONTEXT);
        verify(llmClient, times(2)).chat(messagesCaptor.capture(), anyList());
        assertThat(messagesCaptor.getAllValues().get(1).get(1))
                .isEqualTo(new LlmMessage(Role.ASSISTANT, List.of(preamble, ORDERS_CALL)));
    }

    @Test
    void answer_severalTextBlocks_joinsWithNewline() {
        AssistantService service = withOrdersTool();
        when(llmClient.chat(anyList(), anyList())).thenReturn(endTurn("Tens 2 encomendas.", "A mais recente é a a2."));

        String answer = service.answer(QUESTION, CONTEXT);

        assertThat(answer).isEqualTo("Tens 2 encomendas.\nA mais recente é a a2.");
    }

    @Test
    void answer_everyRequest_sendsAllToolDefinitions() {
        AssistantService service = withBothTools();
        when(llmClient.chat(anyList(), anyList())).thenReturn(toolUse(ORDERS_CALL), endTurn(ANSWER));
        when(ordersTool.execute(Map.of(), CONTEXT)).thenReturn(ORDERS_JSON);

        service.answer(QUESTION, CONTEXT);

        verify(llmClient, times(2)).chat(anyList(), eq(List.of(ORDERS_DEFINITION, ORDER_DEFINITION)));
    }

    @Test
    void answer_noTools_sendsEmptyDefinitions() {
        AssistantService service = new AssistantService(llmClient, List.of());
        when(llmClient.chat(anyList(), anyList())).thenReturn(endTurn(ANSWER));

        service.answer(QUESTION, CONTEXT);

        verify(llmClient).chat(anyList(), eq(List.of()));
    }

    @Test
    void answer_toolThrows_sendsNeutralErrorResultAndContinues() {
        AssistantService service = withOrdersTool();
        when(llmClient.chat(anyList(), anyList())).thenReturn(toolUse(ORDERS_CALL), endTurn(ANSWER));
        when(ordersTool.execute(Map.of(), CONTEXT)).thenThrow(new ResourceAccessException("Connection refused"));

        String answer = service.answer(QUESTION, CONTEXT);

        assertThat(answer).isEqualTo(ANSWER);
        LlmContent.ToolResult result = lastToolResult();
        assertThat(result.toolCallId()).isEqualTo("tu_1");
        assertThat(result.isError()).isTrue();
        assertThat(result.content()).isNotBlank().doesNotContain("Connection refused");
    }

    @Test
    void answer_unknownTool_sendsErrorResultAndRunsNoTool() {
        AssistantService service = withOrdersTool();
        when(llmClient.chat(anyList(), anyList()))
                .thenReturn(toolUse(new LlmContent.ToolCall("tu_1", "get_my_refunds", Map.of())), endTurn(ANSWER));

        service.answer(QUESTION, CONTEXT);

        assertThat(lastToolResult()).isEqualTo(new LlmContent.ToolResult("tu_1", "Unknown tool: get_my_refunds", true));
        verify(ordersTool, never()).execute(any(), any());
    }

    @Test
    void answer_llmThrows_propagatesLlmExceptionAndRunsNoTool() {
        AssistantService service = withOrdersTool();
        when(llmClient.chat(anyList(), anyList())).thenThrow(new LlmException("Anthropic API returned 529"));

        assertThatThrownBy(() -> service.answer(QUESTION, CONTEXT))
                .isInstanceOf(LlmException.class)
                .hasMessage("Anthropic API returned 529");
        verify(ordersTool, never()).execute(any(), any());
    }

    @ParameterizedTest
    @EnumSource(
            value = StopReason.class,
            names = {"MAX_TOKENS", "OTHER"})
    void answer_unexpectedStopReason_throwsLlmException(StopReason stopReason) {
        AssistantService service = withOrdersTool();
        when(llmClient.chat(anyList(), anyList()))
                .thenReturn(new LlmReply(List.of(new LlmContent.Text("Tens 2 enc")), stopReason, 10, 4096));

        assertThatThrownBy(() -> service.answer(QUESTION, CONTEXT))
                .isInstanceOf(LlmException.class)
                .hasMessageContaining(stopReason.name());
    }

    @Test
    void answer_toolUseWithoutCalls_throwsLlmExceptionAndStops() {
        AssistantService service = withOrdersTool();
        when(llmClient.chat(anyList(), anyList())).thenReturn(toolUse(new LlmContent.Text("Vou ver.")));

        assertThatThrownBy(() -> service.answer(QUESTION, CONTEXT)).isInstanceOf(LlmException.class);
        verify(llmClient, times(1)).chat(anyList(), anyList());
        verify(ordersTool, never()).execute(any(), any());
    }

    @Test
    void answer_endTurnWithoutText_throwsLlmException() {
        AssistantService service = withOrdersTool();
        when(llmClient.chat(anyList(), anyList())).thenReturn(endTurn());

        assertThatThrownBy(() -> service.answer(QUESTION, CONTEXT)).isInstanceOf(LlmException.class);
        verify(ordersTool, never()).execute(any(), any());
    }

    @Test
    void answer_toolUseEveryIteration_throwsAfterFiveCalls() {
        AssistantService service = withOrdersTool();
        when(llmClient.chat(anyList(), anyList())).thenReturn(toolUse(ORDERS_CALL));
        when(ordersTool.execute(Map.of(), CONTEXT)).thenReturn(ORDERS_JSON);

        assertThatThrownBy(() -> service.answer(QUESTION, CONTEXT))
                .isInstanceOf(ToolLoopLimitExceededException.class)
                .hasMessageContaining("5");
        verify(llmClient, times(5)).chat(anyList(), anyList());
        verify(ordersTool, times(5)).execute(Map.of(), CONTEXT);
    }

    @Test
    void new_duplicateToolNames_throwsIllegalStateException() {
        when(ordersTool.definition()).thenReturn(ORDERS_DEFINITION);
        when(orderTool.definition()).thenReturn(ORDERS_DEFINITION);

        assertThatThrownBy(() -> new AssistantService(llmClient, List.of(ordersTool, orderTool)))
                .isInstanceOf(IllegalStateException.class);
    }

    private AssistantService withOrdersTool() {
        when(ordersTool.definition()).thenReturn(ORDERS_DEFINITION);
        return new AssistantService(llmClient, List.of(ordersTool));
    }

    private AssistantService withBothTools() {
        when(ordersTool.definition()).thenReturn(ORDERS_DEFINITION);
        when(orderTool.definition()).thenReturn(ORDER_DEFINITION);
        return new AssistantService(llmClient, List.of(ordersTool, orderTool));
    }

    private LlmContent.ToolResult lastToolResult() {
        verify(llmClient, times(2)).chat(messagesCaptor.capture(), anyList());
        return (LlmContent.ToolResult)
                messagesCaptor.getAllValues().get(1).getLast().content().getFirst();
    }

    private static LlmReply endTurn(String... texts) {
        List<LlmContent> content =
                Arrays.stream(texts).<LlmContent>map(LlmContent.Text::new).toList();
        return new LlmReply(content, StopReason.END_TURN, 10, 5);
    }

    private static LlmReply toolUse(LlmContent... content) {
        return new LlmReply(List.of(content), StopReason.TOOL_USE, 10, 5);
    }
}
