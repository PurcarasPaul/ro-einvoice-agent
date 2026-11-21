package ro.einvoice.agent;

import java.util.Map;

/**
 * USD per million tokens. Anthropic first-party list prices as of 2026-11; check
 * https://docs.claude.com/en/docs/about-claude/pricing before trusting a cost figure.
 * Cache writes (5-minute TTL) cost 1.25x input; Haiku 5.5's cache-read price is assumed at 10% of input.
 */
public record Pricing(double inputPerM, double outputPerM, double cacheWritePerM, double cacheReadPerM) {

    private static final Map<String, Pricing> TABLE = Map.of(
            "claude-opus-5-5", new Pricing(4.00, 20.00, 5.00, 0.20),
            "claude-sonnet-5-5", new Pricing(2.00, 10.00, 2.50, 0.10),
            "claude-haiku-5-5", new Pricing(0.10, 0.50, 0.125, 0.01));

    /** Price for a model id; unknown models (and the offline baseline) cost 0 and are flagged in reports. */
    public static Pricing forModel(String model) {
        return TABLE.getOrDefault(model, new Pricing(0, 0, 0, 0));
    }

    public static boolean known(String model) {
        return TABLE.containsKey(model);
    }

    public double cost(TokenUsage u) {
        return (u.input() * inputPerM + u.output() * outputPerM
                + u.cacheWrite() * cacheWritePerM + u.cacheRead() * cacheReadPerM) / 1_000_000.0;
    }
}
