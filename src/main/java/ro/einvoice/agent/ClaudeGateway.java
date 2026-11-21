package ro.einvoice.agent;

import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;

/**
 * The single seam between the agent and the Messages API. The live implementation calls Claude; the
 * cassette implementation records and replays exchanges so evals run in CI without an API key.
 */
public interface ClaudeGateway {

    Exchange send(MessageCreateParams params);

    /** One model call: the response, how long it took, and whether it came from a recording. */
    record Exchange(Message message, long latencyMs, boolean replayed) {
    }
}
