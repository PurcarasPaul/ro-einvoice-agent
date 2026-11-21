package ro.einvoice.eval;

import ro.einvoice.agent.TokenUsage;
import ro.einvoice.eval.EvalRunner.CaseResult;
import ro.einvoice.eval.FieldScorer.Group;
import ro.einvoice.eval.FieldScorer.GroupScore;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** Writes {@code report.md} (for people) and {@code report.json} (for diffs and dashboards). */
public final class EvalReportWriter {

    private static final JsonMapper JSON = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();

    public void write(EvalSummary s, Path dir) throws IOException {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("report.md"), markdown(s), StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("report.json"), JSON.writeValueAsString(json(s)), StandardCharsets.UTF_8);
    }

    public String markdown(EvalSummary s) {
        StringBuilder sb = new StringBuilder();
        GroupScore o = s.overall();
        TokenUsage t = s.tokens();
        sb.append("# Eval report: ").append(s.extractor()).append("\n\n");
        sb.append("Mode: **").append(s.mode()).append("** · cases: ").append(s.total()).append(" · finished ")
                .append(s.finishedAt()).append(s.stoppedByBudget() ? " · **stopped by the budget cap**" : "").append("\n\n");
        sb.append("| Metric | Value |\n|---|---|\n");
        row(sb, "Field precision", pct(o.precision()));
        row(sb, "Field recall", pct(o.recall()));
        row(sb, "Field F1", pct(o.f1()));
        row(sb, "Invoices with every field right", s.perfectInvoices() + " / " + s.total());
        row(sb, "Valid CIUS-RO UBL (local validator)", s.valid() + " / " + s.total() + " (" + pct(s.validRate()) + ")");
        row(sb, "Valid at the first submission", s.validFirstTry() + " / " + s.total());
        row(sb, "Fixed by the self-correction loop", String.valueOf(s.selfCorrected()));
        row(sb, "Model calls per invoice (mean)", String.format(Locale.ROOT, "%.2f", s.meanModelCalls()));
        row(sb, "Cost per invoice (list price)", usd(s.costPerInvoice()));
        row(sb, "Total cost", usd(s.totalCost()));
        row(sb, "Latency p50 / p95", s.latencyPercentile(0.5) + " ms / " + s.latencyPercentile(0.95) + " ms");
        row(sb, "Tokens in / out / cache read", t.input() + " / " + t.output() + " / " + t.cacheRead());
        sb.append("\n## By field group\n\n| Group | Precision | Recall | F1 | Fields |\n|---|---|---|---|---|\n");
        s.byGroup().forEach((g, gs) -> sb.append("| ").append(g.name().toLowerCase(Locale.ROOT)).append(" | ")
                .append(pct(gs.precision())).append(" | ").append(pct(gs.recall())).append(" | ").append(pct(gs.f1()))
                .append(" | ").append(gs.expected()).append(" |\n"));
        sb.append("\n## By invoice kind (F1)\n\n| Tag | F1 |\n|---|---|\n");
        s.f1ByTag().forEach((k, v) -> sb.append("| ").append(k).append(" | ").append(pct(v)).append(" |\n"));
        sb.append("\n## Cases\n\n| Case | Tags | Status | Tries | F1 | Cost | Latency | First mismatches |\n|---|---|---|---|---|---|---|---|\n");
        for (CaseResult c : s.cases()) {
            String mm = c.score().mismatches().stream().limit(3)
                    .map(m -> "`" + m.field() + "`").collect(Collectors.joining(", "));
            if (c.error() != null) {
                mm = "error: " + c.error().replace("|", "/");
            }
            sb.append("| ").append(c.id()).append(" | ").append(String.join(", ", c.tags())).append(" | ")
                    .append(c.status()).append(" | ").append(c.submissions()).append(" | ")
                    .append(pct(c.score().total().f1())).append(" | ").append(usd(c.costUsd())).append(" | ")
                    .append(c.latencyMs()).append(" ms | ").append(mm).append(" |\n");
        }
        Map<String, Integer> byField = s.mismatchesByField();
        if (!byField.isEmpty()) {
            sb.append("\n## Most frequent field errors\n\n| Field | Errors |\n|---|---|\n");
            byField.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(12)
                    .forEach(e -> sb.append("| `").append(e.getKey()).append("` | ").append(e.getValue()).append(" |\n"));
        }
        sb.append("\nScoring: see `FieldScorer` (precision = correct / predicted fields, recall = correct / expected fields; ")
                .append("amounts compared as numbers, text normalised). Costs are list prices from `Pricing`.\n");
        return sb.toString();
    }

    private static Map<String, Object> json(EvalSummary s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("extractor", s.extractor());
        m.put("mode", s.mode());
        m.put("finishedAt", s.finishedAt());
        m.put("stoppedByBudget", s.stoppedByBudget());
        GroupScore o = s.overall();
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("cases", s.total());
        metrics.put("precision", round(o.precision()));
        metrics.put("recall", round(o.recall()));
        metrics.put("f1", round(o.f1()));
        metrics.put("perfectInvoices", s.perfectInvoices());
        metrics.put("valid", s.valid());
        metrics.put("validRate", round(s.validRate()));
        metrics.put("validFirstTry", s.validFirstTry());
        metrics.put("selfCorrected", s.selfCorrected());
        metrics.put("meanModelCalls", round(s.meanModelCalls()));
        metrics.put("costPerInvoiceUsd", round(s.costPerInvoice()));
        metrics.put("totalCostUsd", round(s.totalCost()));
        metrics.put("latencyP50Ms", s.latencyPercentile(0.5));
        metrics.put("latencyP95Ms", s.latencyPercentile(0.95));
        metrics.put("tokens", s.tokens());
        m.put("metrics", metrics);
        Map<String, Object> groups = new LinkedHashMap<>();
        s.byGroup().forEach((g, gs) -> groups.put(g.name().toLowerCase(Locale.ROOT),
                Map.of("precision", round(gs.precision()), "recall", round(gs.recall()), "f1", round(gs.f1()))));
        m.put("groups", groups);
        m.put("f1ByTag", s.f1ByTag().entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, e -> round(e.getValue()), (a, b) -> a, LinkedHashMap::new)));
        m.put("cases", s.cases().stream().map(c -> {
            Map<String, Object> cm = new LinkedHashMap<>();
            cm.put("id", c.id());
            cm.put("tags", c.tags());
            cm.put("status", c.status().name());
            cm.put("submissions", c.submissions());
            cm.put("modelCalls", c.modelCalls());
            cm.put("f1", round(c.score().total().f1()));
            cm.put("costUsd", round(c.costUsd()));
            cm.put("latencyMs", c.latencyMs());
            cm.put("error", c.error());
            cm.put("mismatches", c.score().mismatches());
            cm.put("trace", c.trace());
            return cm;
        }).toList());
        return m;
    }

    private static void row(StringBuilder sb, String k, String v) {
        sb.append("| ").append(k).append(" | ").append(v).append(" |\n");
    }

    static String pct(double v) {
        return String.format(Locale.ROOT, "%.1f%%", v * 100);
    }

    static String usd(double v) {
        return String.format(Locale.ROOT, "$%.4f", v);
    }

    private static double round(double v) {
        return Math.round(v * 10000) / 10000.0;
    }

    static List<Group> groups() {
        return List.of(Group.values());
    }
}
