package ro.einvoice.agent;

/**
 * Knobs of the extraction agent.
 *
 * @param model       Claude model id
 * @param effort      output effort: low, medium, high, xhigh or max
 * @param maxTokens   per-call output cap (thinking included)
 * @param maxRetries  extra submit_invoice attempts after the first one fails validation
 * @param maxTurns    hard cap on model calls per invoice
 * @param strictTools ask the API to enforce the tool schemas exactly
 */
public record AgentSettings(String model, String effort, long maxTokens, int maxRetries, int maxTurns,
                            boolean strictTools) {

    public static AgentSettings defaults() {
        return new AgentSettings("claude-opus-5-5", "low", 16_000, 2, 8, true);
    }

    public AgentSettings withModel(String m) {
        return new AgentSettings(m, effort, maxTokens, maxRetries, maxTurns, strictTools);
    }

    public AgentSettings withEffort(String e) {
        return new AgentSettings(model, e, maxTokens, maxRetries, maxTurns, strictTools);
    }
}
