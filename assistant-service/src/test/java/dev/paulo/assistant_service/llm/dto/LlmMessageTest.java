package dev.paulo.assistant_service.llm.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.paulo.assistant_service.llm.dto.LlmMessage.Role;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class LlmMessageTest {

    private static final LlmContent QUESTION = new LlmContent.Text("onde está a encomenda a1?");
    private static final LlmContent FOLLOW_UP = new LlmContent.Text("e a b7?");

    @Test
    void new_sourceListMutatedAfter_contentUnchanged() {
        List<LlmContent> source = new ArrayList<>(List.of(QUESTION));
        LlmMessage message = new LlmMessage(Role.USER, source);

        source.clear();
        source.add(FOLLOW_UP);

        assertThat(message.content()).containsExactly(QUESTION);
    }

    @Test
    void new_nullElement_throws() {
        List<LlmContent> source = Arrays.asList(QUESTION, null);

        assertThatThrownBy(() -> new LlmMessage(Role.USER, source)).isInstanceOf(NullPointerException.class);
    }
}
