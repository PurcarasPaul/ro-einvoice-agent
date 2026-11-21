package ro.einvoice.agent;

import com.anthropic.models.messages.Usage;

/** Token counts summed over the model calls of one extraction. */
public record TokenUsage(long input, long output, long cacheWrite, long cacheRead) {

    public static final TokenUsage ZERO = new TokenUsage(0, 0, 0, 0);

    public static TokenUsage of(Usage u) {
        return new TokenUsage(u.inputTokens(), u.outputTokens(),
                u.cacheCreationInputTokens().orElse(0L), u.cacheReadInputTokens().orElse(0L));
    }

    public TokenUsage plus(TokenUsage o) {
        return new TokenUsage(input + o.input, output + o.output, cacheWrite + o.cacheWrite, cacheRead + o.cacheRead);
    }
}
