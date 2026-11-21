package ro.einvoice.eval;

import ro.einvoice.agent.DocumentInput;
import ro.einvoice.agent.ExtractionResult;
import ro.einvoice.agent.InvoiceExtractor;
import ro.einvoice.agent.TokenUsage;
import ro.einvoice.model.Invoice;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Runs an extractor over the golden set and scores every case. */
public final class EvalRunner {

    static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    public record GoldenCase(String id, List<String> tags, Path input, Invoice expected) {
    }

    public record CaseResult(String id, List<String> tags, ExtractionResult.Status status, int submissions,
                             int modelCalls, FieldScorer.Score score, TokenUsage usage, double costUsd,
                             long latencyMs, String error, List<String> trace) {
    }

    private final FieldScorer scorer = new FieldScorer();

    public static List<GoldenCase> load(Path golden, Set<String> only) {
        try {
            JsonNode manifest = JSON.readTree(Files.readString(golden.resolve("manifest.json")));
            List<GoldenCase> out = new ArrayList<>();
            for (JsonNode c : manifest) {
                String id = c.path("id").asString();
                if (only != null && !only.isEmpty() && !only.contains(id)) {
                    continue;
                }
                Path dir = golden.resolve("cases").resolve(id);
                List<String> tags = new ArrayList<>();
                c.path("tags").forEach(t -> tags.add(t.asString()));
                Invoice expected = JSON.readValue(Files.readString(dir.resolve("expected.json")), Invoice.class);
                out.add(new GoldenCase(id, List.copyOf(tags), dir.resolve(c.path("input").asString()), expected));
            }
            return out;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read the golden set in " + golden, e);
        }
    }

    /**
     * Runs every case in order. Stops early, marking the summary, once the summed cost reaches {@code budgetUsd}
     * (a guard for live runs that spend real money).
     */
    public EvalSummary run(InvoiceExtractor extractor, String mode, List<GoldenCase> cases, double budgetUsd,
                           Consumer<String> log) {
        List<CaseResult> results = new ArrayList<>();
        double spent = 0;
        boolean stopped = false;
        for (GoldenCase c : cases) {
            if (spent >= budgetUsd) {
                stopped = true;
                log.accept("budget of $" + budgetUsd + " reached; stopping before " + c.id());
                break;
            }
            ExtractionResult r = extractor.extract(DocumentInput.load(c.input()));
            FieldScorer.Score s = scorer.score(c.expected(), r.invoice());
            spent += r.costUsd();
            results.add(new CaseResult(c.id(), c.tags(), r.status(), r.submissions(), r.modelCalls(), s, r.usage(),
                    r.costUsd(), r.latencyMs(), r.error(), r.trace()));
            log.accept(String.format("%s  %-13s tries=%d  F1=%.3f  $%.4f  %d ms%s", c.id(), r.status(), r.submissions(),
                    s.total().f1(), r.costUsd(), r.latencyMs(), r.error() == null ? "" : "  (" + r.error() + ")"));
        }
        return new EvalSummary(extractor.name(), mode, java.time.Instant.now().toString(), List.copyOf(results), stopped);
    }
}
