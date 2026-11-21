package ro.einvoice.eval;

import ro.einvoice.agent.ExtractionResult.Status;
import ro.einvoice.agent.TokenUsage;
import ro.einvoice.eval.EvalRunner.CaseResult;
import ro.einvoice.eval.FieldScorer.Group;
import ro.einvoice.eval.FieldScorer.GroupScore;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Aggregated eval metrics. All numbers in the report are derived here, so the markdown and JSON agree. */
public record EvalSummary(String extractor, String mode, String finishedAt, List<CaseResult> cases,
                          boolean stoppedByBudget) {

    public int total() {
        return cases.size();
    }

    public long valid() {
        return cases.stream().filter(c -> c.status() == Status.VALID).count();
    }

    public long validFirstTry() {
        return cases.stream().filter(c -> c.status() == Status.VALID && c.submissions() == 1).count();
    }

    public long selfCorrected() {
        return cases.stream().filter(c -> c.status() == Status.VALID && c.submissions() > 1).count();
    }

    public double validRate() {
        return total() == 0 ? 0 : (double) valid() / total();
    }

    public long perfectInvoices() {
        return cases.stream().filter(c -> c.score().mismatches().isEmpty()).count();
    }

    public GroupScore overall() {
        return cases.stream().map(c -> c.score().total()).reduce(new GroupScore(0, 0, 0), GroupScore::plus);
    }

    public Map<Group, GroupScore> byGroup() {
        Map<Group, GroupScore> m = new LinkedHashMap<>();
        for (Group g : Group.values()) {
            m.put(g, cases.stream().map(c -> c.score().groups().get(g)).reduce(new GroupScore(0, 0, 0), GroupScore::plus));
        }
        return m;
    }

    public double totalCost() {
        return cases.stream().mapToDouble(CaseResult::costUsd).sum();
    }

    public double costPerInvoice() {
        return total() == 0 ? 0 : totalCost() / total();
    }

    public TokenUsage tokens() {
        return cases.stream().map(CaseResult::usage).reduce(TokenUsage.ZERO, TokenUsage::plus);
    }

    public long latencyPercentile(double p) {
        long[] l = cases.stream().mapToLong(CaseResult::latencyMs).sorted().toArray();
        if (l.length == 0) {
            return 0;
        }
        int idx = (int) Math.ceil(p * l.length) - 1;
        return l[Math.max(0, Math.min(idx, l.length - 1))];
    }

    public double meanModelCalls() {
        return cases.stream().mapToInt(CaseResult::modelCalls).average().orElse(0);
    }

    /** How often each field went wrong, with line and VAT indexes folded: lines[*].netAmount. */
    public Map<String, Integer> mismatchesByField() {
        Map<String, Integer> m = new TreeMap<>();
        for (CaseResult c : cases) {
            c.score().mismatches().forEach(x -> m.merge(x.field().replaceAll("\\[[^]]*]", "[*]"), 1, Integer::sum));
        }
        return m;
    }

    /** F1 per tag, to see which kind of invoice is hard. */
    public Map<String, Double> f1ByTag() {
        Map<String, GroupScore> acc = new TreeMap<>();
        for (CaseResult c : cases) {
            for (String t : c.tags()) {
                acc.merge(t, c.score().total(), GroupScore::plus);
            }
        }
        Map<String, Double> out = new LinkedHashMap<>();
        acc.forEach((k, v) -> out.put(k, v.f1()));
        return out;
    }
}
