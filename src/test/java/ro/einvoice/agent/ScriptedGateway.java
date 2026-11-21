package ro.einvoice.agent;

import com.anthropic.core.ObjectMappers;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;

/** A fake model: returns scripted responses in order and keeps every request for assertions. */
final class ScriptedGateway implements ClaudeGateway {

    final List<MessageCreateParams> requests = new ArrayList<>();
    private final Deque<Message> script = new ArrayDeque<>();

    ScriptedGateway then(Message m) {
        script.add(m);
        return this;
    }

    @Override
    public Exchange send(MessageCreateParams params) {
        requests.add(params);
        if (script.isEmpty()) {
            throw new AssertionError("the agent made more model calls than scripted");
        }
        return new Exchange(script.poll(), 100, false);
    }

    /** One assistant message with the given tool calls. */
    static Message toolCalls(Map<String, Object>... calls) {
        List<Map<String, Object>> content = new ArrayList<>();
        int i = 0;
        for (Map<String, Object> c : calls) {
            content.add(Map.of("type", "tool_use", "id", "toolu_" + (i++) + "_" + System.nanoTime(),
                    "name", c.get("name"), "input", c.get("input")));
        }
        return message(content, "tool_use");
    }

    static Map<String, Object> call(String name, Object input) {
        return Map.of("name", name, "input", input);
    }

    static Message text(String text, String stopReason) {
        return message(List.of(Map.of("type", "text", "text", text)), stopReason);
    }

    private static Message message(List<Map<String, Object>> content, String stopReason) {
        Map<String, Object> m = Map.of(
                "id", "msg_test", "type", "message", "role", "assistant", "model", "claude-opus-5-5",
                "content", content, "stop_reason", stopReason,
                "usage", Map.of("input_tokens", 1000, "output_tokens", 200));
        try {
            var mapper = ObjectMappers.jsonMapper();
            return mapper.readValue(mapper.writeValueAsString(m), Message.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
