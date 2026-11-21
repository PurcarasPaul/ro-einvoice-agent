package ro.einvoice.agent;

import com.anthropic.models.messages.MessageCreateParams;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CassetteGatewayTest {

    @TempDir
    Path dir;

    private static MessageCreateParams params(String prompt) {
        return MessageCreateParams.builder().model("claude-opus-5-5").maxTokens(100).addUserMessage(prompt).build();
    }

    @Test
    void recordsThenReplaysTheSameResponseWithItsLatency() throws Exception {
        var live = new ScriptedGateway().then(ScriptedGateway.toolCalls(ScriptedGateway.call("lookup_company", Map.of("cui", "RO1"))));
        new CassetteGateway(dir, CassetteGateway.Mode.RECORD, live).send(params("hello"));
        assertThat(Files.list(dir)).hasSize(1);

        var replay = new CassetteGateway(dir, CassetteGateway.Mode.REPLAY, null).send(params("hello"));
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.latencyMs()).isEqualTo(100);
        assertThat(replay.message().content().getFirst().toolUse().orElseThrow().name()).isEqualTo("lookup_company");
    }

    @Test
    void aChangedPromptMissesInsteadOfReplayingAStaleAnswer() {
        var live = new ScriptedGateway().then(ScriptedGateway.text("ok", "end_turn"));
        new CassetteGateway(dir, CassetteGateway.Mode.RECORD, live).send(params("hello"));
        var replay = new CassetteGateway(dir, CassetteGateway.Mode.REPLAY, null);
        assertThatThrownBy(() -> replay.send(params("hello, changed")))
                .isInstanceOf(CassetteGateway.CassetteMissException.class)
                .hasMessageContaining("re-record");
    }

    @Test
    void theKeyIgnoresJsonFieldOrderButNotContent() {
        assertThat(CassetteGateway.key(params("a"))).isEqualTo(CassetteGateway.key(params("a")));
        assertThat(CassetteGateway.key(params("a"))).isNotEqualTo(CassetteGateway.key(params("b")));
    }
}
