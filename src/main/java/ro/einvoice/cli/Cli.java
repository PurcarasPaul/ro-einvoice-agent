package ro.einvoice.cli;

import ro.einvoice.agent.AgentSettings;
import ro.einvoice.agent.CassetteGateway;
import ro.einvoice.agent.ClaudeGateway;
import ro.einvoice.agent.DocumentInput;
import ro.einvoice.agent.ExtractionResult;
import ro.einvoice.agent.InvoiceAgent;
import ro.einvoice.agent.InvoiceExtractor;
import ro.einvoice.agent.LiveClaudeGateway;
import ro.einvoice.agent.Pricing;
import ro.einvoice.baseline.HeuristicExtractor;
import ro.einvoice.eval.EvalReportWriter;
import ro.einvoice.eval.EvalRunner;
import ro.einvoice.eval.EvalSummary;
import ro.einvoice.eval.GoldenSetGenerator;
import ro.einvoice.model.Invoice;
import ro.einvoice.registry.AnafCompanyRegistry;
import ro.einvoice.registry.CompanyRegistry;
import ro.einvoice.registry.FixtureCompanyRegistry;
import ro.einvoice.registry.LookupResult;
import ro.einvoice.ubl.UblWriter;
import ro.einvoice.validation.AnafOfficialValidator;
import ro.einvoice.validation.CiusRoValidator;
import ro.einvoice.validation.ValidationReport;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Command line. Plain Java (no Spring context) so commands start in well under a second; the MCP server
 * mode boots Spring instead. Run without arguments for help.
 */
public final class Cli {

    static final Path GOLDEN = Path.of("eval/golden");
    static final Path CASSETTES = Path.of("eval/cassettes");
    private static final JsonMapper JSON = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    private Cli() {
    }

    public static int run(String[] args) throws Exception {
        if (args.length == 0 || args[0].equals("help") || args[0].equals("--help")) {
            System.out.println(HELP);
            return 0;
        }
        Map<String, String> opt = options(Arrays.copyOfRange(args, 1, args.length));
        List<String> pos = positional(Arrays.copyOfRange(args, 1, args.length));
        return switch (args[0]) {
            case "lookup" -> lookup(pos);
            case "validate" -> validate(pos, opt);
            case "extract" -> extract(pos, opt);
            case "eval" -> eval(opt);
            case "generate-golden" -> {
                new GoldenSetGenerator().generate(Path.of(pos.isEmpty() ? GOLDEN.toString() : pos.get(0)),
                        pos.size() > 1 ? Path.of(pos.get(1)) : null);
                System.out.println("golden set written");
                yield 0;
            }
            case "official-check" -> officialCheck(opt);
            case "rules" -> {
                System.out.print(rulesMarkdown());
                yield 0;
            }
            default -> {
                System.err.println("Unknown command " + args[0] + "\n\n" + HELP);
                yield 2;
            }
        };
    }

    private static int lookup(List<String> pos) {
        if (pos.isEmpty()) {
            System.err.println("usage: lookup <cui>");
            return 2;
        }
        LookupResult r = new AnafCompanyRegistry().lookup(pos.get(0));
        System.out.println(JSON.writeValueAsString(r));
        return r instanceof LookupResult.Found ? 0 : 1;
    }

    private static int validate(List<String> pos, Map<String, String> opt) throws Exception {
        if (pos.isEmpty()) {
            System.err.println("usage: validate <invoice.xml> [--official]");
            return 2;
        }
        String xml = Files.readString(Path.of(pos.get(0)), StandardCharsets.UTF_8);
        ValidationReport report = new CiusRoValidator().validateXml(xml);
        System.out.println((report.valid() ? "VALID" : "INVALID") + " (local, " + report.rulesChecked() + " rules)");
        report.violations().forEach(v -> System.out.println("  " + v));
        AnafOfficialValidator.Result r = null;
        if (opt.containsKey("official")) {
            r = new AnafOfficialValidator(Duration.ofSeconds(2)).validate(xml);
            System.out.println(verdict(r) + " (ANAF official validator)" + (r.error() == null ? "" : ": " + r.error()));
            r.messages().forEach(m -> System.out.println("  " + AnafOfficialValidator.summary(m, 110)));
        }
        return validateExitCode(report.valid(), r);
    }

    static String verdict(AnafOfficialValidator.Result r) {
        return r.error() != null ? "NOT CHECKED" : r.ok() ? "VALID" : "INVALID";
    }

    /** 0 only when every validator that was asked accepted the invoice; {@code official} is null when not asked. */
    static int validateExitCode(boolean localValid, AnafOfficialValidator.Result official) {
        return localValid && (official == null || official.ok()) ? 0 : 1;
    }

    private static int extract(List<String> pos, Map<String, String> opt) throws Exception {
        if (pos.isEmpty()) {
            System.err.println("usage: extract <invoice.pdf|.txt> [--out file.xml] [--model id] [--effort level] [--fixtures companies.json] [--replay|--record]");
            return 2;
        }
        CompanyRegistry registry = opt.containsKey("fixtures")
                ? FixtureCompanyRegistry.load(Path.of(opt.get("fixtures"))) : new AnafCompanyRegistry();
        AgentSettings settings = settings(opt);
        ClaudeGateway gateway = gateway(opt, settings.model());
        ExtractionResult r = new InvoiceAgent(gateway, registry, settings).extract(DocumentInput.load(Path.of(pos.get(0))));
        r.trace().forEach(System.out::println);
        System.out.printf("%n%s after %d submission(s), %d model call(s), $%.4f, %d ms%n", r.status(), r.submissions(),
                r.modelCalls(), r.costUsd(), r.latencyMs());
        if (r.error() != null) {
            System.out.println("error: " + r.error());
        }
        if (r.report() != null) {
            r.report().fatal().forEach(v -> System.out.println("  " + v));
        }
        if (r.ublXml() != null) {
            if (opt.containsKey("out")) {
                Files.writeString(Path.of(opt.get("out")), r.ublXml(), StandardCharsets.UTF_8);
                System.out.println("UBL written to " + opt.get("out"));
            } else if (!opt.containsKey("quiet")) {
                System.out.println(r.ublXml());
            }
        }
        return r.status() == ExtractionResult.Status.VALID ? 0 : 1;
    }

    private static int eval(Map<String, String> opt) throws Exception {
        String mode = opt.getOrDefault("mode", "replay");
        Set<String> only = opt.containsKey("cases") ? Set.of(opt.get("cases").split(",")) : Set.of();
        List<EvalRunner.GoldenCase> cases = EvalRunner.load(GOLDEN, only);
        var registry = FixtureCompanyRegistry.load(GOLDEN.resolve("companies.json"));
        AgentSettings settings = settings(opt);
        InvoiceExtractor extractor = switch (mode) {
            case "baseline" -> new HeuristicExtractor(registry);
            case "replay" -> new InvoiceAgent(new CassetteGateway(cassetteDir(settings), CassetteGateway.Mode.REPLAY, null), registry, settings);
            case "record" -> new InvoiceAgent(new CassetteGateway(cassetteDir(settings), CassetteGateway.Mode.RECORD, LiveClaudeGateway.fromEnv()), registry, settings);
            case "live" -> new InvoiceAgent(LiveClaudeGateway.fromEnv(), registry, settings);
            default -> throw new IllegalArgumentException("--mode must be baseline, replay, record or live");
        };
        double budget = Double.parseDouble(opt.getOrDefault("budget-usd", "5"));
        if ((mode.equals("record") || mode.equals("live")) && !Pricing.known(settings.model())) {
            System.err.println("No price known for " + settings.model() + "; refusing to spend without a cost estimate.");
            return 2;
        }
        System.out.println("eval: " + extractor.name() + ", mode " + mode + ", " + cases.size() + " cases"
                + (mode.equals("record") || mode.equals("live") ? ", budget $" + budget : ""));
        EvalSummary summary = new EvalRunner().run(extractor, mode, cases, budget, System.out::println);
        Path out = Path.of(opt.getOrDefault("out", "eval/reports/" + slug(mode.equals("baseline") ? "baseline" : settings.model() + "-" + settings.effort())));
        new EvalReportWriter().write(summary, out);
        System.out.printf("%nF1 %.1f%%  valid %d/%d  $%.4f/invoice  -> %s%n", summary.overall().f1() * 100,
                summary.valid(), summary.total(), summary.costPerInvoice(), out.resolve("report.md"));
        // A missing key, an API outage or a stale recording must not look like a green eval.
        return summary.total() == 0 || summary.cases().stream().anyMatch(c -> c.status() == ExtractionResult.Status.ERROR) ? 1 : 0;
    }

    /** Validates every golden invoice with ANAF's official validator, 2 s apart, and writes a JSON summary. */
    private static int officialCheck(Map<String, String> opt) throws Exception {
        var validator = new AnafOfficialValidator(Duration.ofSeconds(2));
        var writer = new UblWriter();
        Map<String, Object> results = new LinkedHashMap<>();
        int ok = 0;
        List<EvalRunner.GoldenCase> cases = EvalRunner.load(GOLDEN, Set.of());
        for (EvalRunner.GoldenCase c : cases) {
            Invoice inv = c.expected();
            var r = validator.validate(writer.write(inv));
            if (r.ok()) ok++;
            List<String> codes = r.messages().stream().map(AnafOfficialValidator::code).toList();
            System.out.println(c.id() + "  " + (r.ok() ? "ok" : "nok " + codes + (r.error() == null ? "" : " " + r.error())));
            Map<String, Object> m = new HashMap<>();
            m.put("ok", r.ok());
            m.put("codes", codes);
            if (r.error() != null) m.put("error", r.error());
            m.put("tags", c.tags());
            results.put(c.id(), m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("checkedAt", java.time.Instant.now().toString());
        out.put("endpoint", AnafOfficialValidator.ENDPOINT);
        out.put("ok", ok);
        out.put("total", cases.size());
        out.put("cases", results);
        Path file = Path.of(opt.getOrDefault("out", "eval/official-validation.json"));
        Files.writeString(file, JSON.writeValueAsString(out), StandardCharsets.UTF_8);
        System.out.println(ok + "/" + cases.size() + " accepted by ANAF -> " + file);
        return 0;
    }

    /** The rule catalogue as markdown (docs/RULES.md is generated from this). */
    public static String rulesMarkdown() {
        StringBuilder sb = new StringBuilder("# Validation rules\n\nGenerated by `java -jar target/ro-einvoice-agent.jar rules`. ")
                .append(CiusRoValidator.RULES.size()).append(" rules. `BR-*` ids are the official EN 16931 / CIUS-RO ids; ")
                .append("`RO-L*` are local checks written from the CIUS-RO specification without an official id. ")
                .append("Every rule is fatal.\n\n| Id | Source | Rule |\n|---|---|---|\n");
        CiusRoValidator.RULES.forEach(r -> sb.append("| ").append(r.id()).append(" | ").append(r.source()).append(" | ")
                .append(r.description().replace("|", "/")).append(" |\n"));
        return sb.toString();
    }

    static AgentSettings settings(Map<String, String> opt) {
        AgentSettings s = AgentSettings.defaults();
        if (opt.containsKey("model")) s = s.withModel(opt.get("model"));
        if (opt.containsKey("effort")) s = s.withEffort(opt.get("effort"));
        return s;
    }

    private static ClaudeGateway gateway(Map<String, String> opt, String model) {
        if (opt.containsKey("replay")) {
            return new CassetteGateway(Path.of(opt.getOrDefault("cassettes", "eval/cassettes/demo")), CassetteGateway.Mode.REPLAY, null);
        }
        if (opt.containsKey("record")) {
            return new CassetteGateway(Path.of(opt.getOrDefault("cassettes", "eval/cassettes/demo")), CassetteGateway.Mode.RECORD, LiveClaudeGateway.fromEnv());
        }
        return LiveClaudeGateway.fromEnv();
    }

    static Path cassetteDir(AgentSettings s) {
        return CASSETTES.resolve(slug(s.model() + "-" + s.effort()));
    }

    static String slug(String s) {
        return s.toLowerCase().replaceAll("[^a-z0-9.-]+", "-");
    }

    private static Map<String, String> options(String[] args) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (args[i].startsWith("--")) {
                String key = args[i].substring(2);
                boolean hasValue = !FLAGS.contains(key) && i + 1 < args.length && !args[i + 1].startsWith("--");
                m.put(key, hasValue ? args[++i] : "true");
            }
        }
        return m;
    }

    private static List<String> positional(String[] args) {
        List<String> out = new java.util.ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            if (args[i].startsWith("--")) {
                if (i + 1 < args.length && !args[i + 1].startsWith("--") && !FLAGS.contains(args[i].substring(2))) i++;
            } else {
                out.add(args[i]);
            }
        }
        return out;
    }

    private static final Set<String> FLAGS = Set.of("official", "replay", "record", "quiet");

    static final String HELP = """
            ro-einvoice-agent: Romanian e-Factura (CIUS-RO) extraction agent, validator and MCP server

              lookup <cui>                         ANAF register lookup (public web service, 1 req/s)
              validate <invoice.xml> [--official]  local CIUS-RO rules; --official also asks ANAF's validator
              extract <file.pdf|txt> [--out x.xml] [--model id] [--effort low|medium|high] [--fixtures f.json]
                                                   run the agent (needs ANTHROPIC_API_KEY in the environment)
              eval [--mode replay|record|live|baseline] [--model id] [--effort e] [--cases case-01,..] [--budget-usd 5]
                                                   score an extractor on the golden set; writes eval/reports/<name>/
              official-check                       send the 25 golden invoices to ANAF's validator (2 s apart)
              generate-golden [dir] [font.ttf]     rebuild the synthetic golden set
              rules                                print the validation rule catalogue as markdown
              mcp                                  start the MCP server on stdio (for Claude Desktop / Claude Code)
            """;
}
