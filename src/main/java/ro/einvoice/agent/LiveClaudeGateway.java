package ro.einvoice.agent;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.messages.MessageCreateParams;

/** Calls the Claude Messages API. The key is read by the SDK from {@code ANTHROPIC_API_KEY}; this code never sees it. */
public final class LiveClaudeGateway implements ClaudeGateway {

    private final AnthropicClient client;

    public LiveClaudeGateway(AnthropicClient client) {
        this.client = client;
    }

    public static LiveClaudeGateway fromEnv() {
        if (System.getenv("ANTHROPIC_API_KEY") == null || System.getenv("ANTHROPIC_API_KEY").isBlank()) {
            throw new IllegalStateException("ANTHROPIC_API_KEY is not set. Set it in your shell to use the live model, "
                    + "or run with --mode replay to use the recorded responses.");
        }
        return new LiveClaudeGateway(AnthropicOkHttpClient.fromEnv());
    }

    @Override
    public Exchange send(MessageCreateParams params) {
        long t0 = System.nanoTime();
        var message = client.messages().create(params);
        return new Exchange(message, (System.nanoTime() - t0) / 1_000_000, false);
    }
}
