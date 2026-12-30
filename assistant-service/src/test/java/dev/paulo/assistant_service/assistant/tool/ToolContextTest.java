package dev.paulo.assistant_service.assistant.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class ToolContextTest {

    @Test
    void toString_always_masksToken() {
        ToolContext context = new ToolContext("eyJ.secret.u1");

        assertThat(context.toString()).doesNotContain("eyJ.secret.u1").contains("***");
    }

    @Test
    void token_validToken_returnsIt() {
        ToolContext context = new ToolContext("eyJ.secret.u1");

        assertThat(context.token()).isEqualTo("eyJ.secret.u1");
    }

    @Test
    void bearer_validToken_prefixesBearer() {
        ToolContext context = new ToolContext("eyJ.secret.u1");

        assertThat(context.bearer()).isEqualTo("Bearer eyJ.secret.u1");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void new_blankToken_throws(String token) {
        assertThatThrownBy(() -> new ToolContext(token)).isInstanceOf(IllegalArgumentException.class);
    }
}
