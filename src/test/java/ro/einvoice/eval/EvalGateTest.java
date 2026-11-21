package ro.einvoice.eval;

import org.junit.jupiter.api.Test;
import ro.einvoice.TestData;
import ro.einvoice.agent.AgentSettings;
import ro.einvoice.agent.CassetteGateway;
import ro.einvoice.agent.InvoiceAgent;
import ro.einvoice.agent.InvoiceExtractor;
import ro.einvoice.baseline.HeuristicExtractor;
import ro.einvoice.registry.FixtureCompanyRegistry;
import tools.jackson.databind.JsonNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The eval as a regression gate. Every recorded model run under {@code eval/cassettes/<model>-<effort>/} is
 * replayed (no API key, no cost) and must stay above its thresholds; the offline baseline always runs.
 * Because cassettes are keyed by the full request, a change to the prompt, the tool schema or the validator
 * messages makes the replay miss and this test fail until the run is re-recorded and re-scored.
 */
class EvalGateTest {

    private final FixtureCompanyRegistry registry = FixtureCompanyRegistry.load(TestData.GOLDEN.resolve("companies.json"));
    private final List<EvalRunner.GoldenCase> cases = EvalRunner.load(TestData.GOLDEN, Set.of());

    @Test
    void baselineStaysAboveItsThresholds() throws Exception {
        gate("baseline", new HeuristicExtractor(registry));
    }

    @Test
    void everyRecordedClaudeRunStaysAboveItsThresholds() throws Exception {
        Path root = Path.of("eval/cassettes");
        List<Path> runs = new ArrayList<>();
        if (Files.isDirectory(root)) {
            try (Stream<Path> s = Files.list(root)) {
                s.filter(Files::isDirectory).filter(p -> !p.getFileName().toString().equals("demo")).forEach(runs::add);
            }
        }
        for (Path run : runs) {
            String key = run.getFileName().toString();             // e.g. claude-opus-5-5-low
            int cut = key.lastIndexOf('-');
            var settings = AgentSettings.defaults().withModel(key.substring(0, cut)).withEffort(key.substring(cut + 1));
            gate(key, new InvoiceAgent(new CassetteGateway(run, CassetteGateway.Mode.REPLAY, null), registry, settings));
        }
    }

    private void gate(String key, InvoiceExtractor extractor) throws Exception {
        JsonNode t = EvalRunner.JSON.readTree(Files.readString(Path.of("eval/thresholds.json"))).path(key);
        assertThat(t.isMissingNode()).as("thresholds for " + key + " in eval/thresholds.json").isFalse();
        EvalSummary s = new EvalRunner().run(extractor, "replay", cases, Double.MAX_VALUE, line -> { });
        assertThat(s.cases()).as(key + ": a replay miss means the prompt or tools changed; re-record")
                .noneMatch(c -> c.error() != null && c.error().contains("No recorded response"));
        assertThat(s.overall().f1()).as(key + " field F1").isGreaterThanOrEqualTo(t.path("minF1").asDouble());
        assertThat(s.valid()).as(key + " valid invoices").isGreaterThanOrEqualTo(t.path("minValid").asLong());
    }
}
