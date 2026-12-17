package ro.einvoice.agent;

import com.anthropic.core.ObjectMappers;
import com.anthropic.errors.BadRequestException;
import com.anthropic.models.messages.Base64PdfSource;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.DocumentBlockParam;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.MessageParam;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.TextBlockParam;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.anthropic.models.messages.ToolUseBlock;
import ro.einvoice.model.Invoice;
import ro.einvoice.registry.CompanyInfo;
import ro.einvoice.registry.CompanyRegistry;
import ro.einvoice.registry.LookupResult;
import ro.einvoice.ubl.UblWriter;
import ro.einvoice.validation.CiusRoValidator;
import ro.einvoice.validation.ValidationReport;
import ro.einvoice.validation.Violation;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The extraction agent: a manual tool-use loop on the Claude Messages API.
 * <pre>
 *   document --> Claude --lookup_company(cui)--> ANAF register --> Claude
 *                       --submit_invoice(json)--> UBL writer --> CIUS-RO validator
 *                                                    | valid: done
 *                                                    | errors: tool_result(is_error) --> Claude fixes, resubmits
 *                                                      (at most maxRetries times)
 * </pre>
 * The loop is written out instead of using the SDK's tool runner so the stop conditions are explicit:
 * it ends on the first valid submission without paying for one more model turn, it counts retries,
 * it enforces a turn cap, and it records tokens, cost and latency per call.
 */
public final class InvoiceAgent implements InvoiceExtractor {

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private final ClaudeGateway gateway;
    private final CompanyRegistry registry;
    private final AgentSettings settings;
    private final String systemPrompt;
    private final UblWriter writer = new UblWriter();
    private final CiusRoValidator validator = new CiusRoValidator();

    public InvoiceAgent(ClaudeGateway gateway, CompanyRegistry registry, AgentSettings settings) {
        this.gateway = gateway;
        this.registry = registry;
        this.settings = settings;
        this.systemPrompt = resource("/prompts/extract-system.md");
    }

    @Override
    public String name() {
        return settings.model() + " (effort " + settings.effort() + ")";
    }

    @Override
    public ExtractionResult extract(DocumentInput doc) {
        var run = new Run();
        List<MessageParam> messages = new ArrayList<>();
        messages.add(firstMessage(doc));
        boolean strict = settings.strictTools();
        boolean nudged = false;

        try {
            while (run.modelCalls < settings.maxTurns()) {
                ClaudeGateway.Exchange ex;
                try {
                    ex = gateway.send(params(messages, strict));
                } catch (BadRequestException e) {
                    if (!strict) {
                        throw e;
                    }
                    // Strict tool schemas have complexity limits; fall back once rather than fail the invoice.
                    run.trace("API rejected the strict schema (" + e.getMessage() + "); retrying without strict mode");
                    strict = false;
                    continue;
                }
                Message msg = ex.message();
                run.account(msg, ex.latencyMs(), settings.model());
                messages.add(msg.toParam());

                StopReason stop = msg.stopReason().orElse(StopReason.END_TURN);
                if (stop.equals(StopReason.REFUSAL)) {
                    return run.error("the model declined the request (stop_reason refusal)");
                }
                if (stop.equals(StopReason.MAX_TOKENS)) {
                    return run.error("the response hit max_tokens (" + settings.maxTokens() + ") before finishing");
                }

                List<ToolUseBlock> calls = msg.content().stream()
                        .flatMap(b -> b.toolUse().stream())
                        .toList();
                if (calls.isEmpty()) {
                    if (run.lastInvoice == null && !nudged) {
                        nudged = true;
                        run.trace("model stopped without submitting; asking it to call submit_invoice");
                        messages.add(userText("You have not called submit_invoice yet. Call it now with the extracted invoice."));
                        continue;
                    }
                    break;
                }

                List<ContentBlockParam> results = new ArrayList<>();
                for (ToolUseBlock call : calls) {
                    if (run.finished) {
                        break; // parallel submissions count against the same retry budget
                    }
                    results.add(ContentBlockParam.ofToolResult(handle(call, run)));
                }
                if (run.finished) {
                    break; // valid, or out of retries: no need to pay for another turn
                }
                messages.add(MessageParam.ofUserOfContentBlockParams(results));
            }
        } catch (CassetteGateway.CassetteMissException e) {
            return run.error(e.getMessage());
        } catch (RuntimeException e) {
            return run.error(e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        return run.result();
    }

    private MessageCreateParams params(List<MessageParam> messages, boolean strict) {
        var b = MessageCreateParams.builder()
                .model(settings.model())
                .maxTokens(settings.maxTokens())
                .systemOfTextBlockParams(List.of(TextBlockParam.builder().text(systemPrompt).build()))
                .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.of(settings.effort())).build())
                // Automatic prompt caching: each turn re-reads the previous turn's prefix from cache.
                .cacheControl(CacheControlEphemeral.builder().build())
                .messages(messages);
        AgentTools.all(strict).forEach(b::addTool);
        return b.build();
    }

    private static MessageParam firstMessage(DocumentInput doc) {
        String intro = "Extract this supplier invoice (file: " + doc.name() + ") and submit it.";
        if (doc.needsNativePdf()) {
            var pdf = DocumentBlockParam.builder()
                    .source(Base64PdfSource.builder().data(Base64.getEncoder().encodeToString(doc.pdf())).build())
                    .title(doc.name())
                    .build();
            return MessageParam.ofUserOfContentBlockParams(List.of(
                    ContentBlockParam.ofDocument(pdf),
                    ContentBlockParam.ofText(TextBlockParam.builder().text(intro).build())));
        }
        return userText(intro + "\n\n<document>\n" + doc.text().strip() + "\n</document>");
    }

    private static MessageParam userText(String text) {
        return MessageParam.ofUserOfContentBlockParams(
                List.of(ContentBlockParam.ofText(TextBlockParam.builder().text(text).build())));
    }

    private ToolResultBlockParam handle(ToolUseBlock call, Run run) {
        var result = ToolResultBlockParam.builder().toolUseId(call.id());
        return switch (call.name()) {
            case AgentTools.LOOKUP -> {
                String cui = String.valueOf(asMap(call).getOrDefault("cui", ""));
                LookupResult r = registry.lookup(cui);
                run.trace("lookup_company(" + cui + ") -> " + describe(r));
                yield switch (r) {
                    case LookupResult.Found f -> result.content(toJson(companyView(f.company()))).build();
                    case LookupResult.NotFound nf -> result.isError(true)
                            .content("No company with CUI " + nf.cui() + " in the ANAF register. Re-check the digits on the document.").build();
                    case LookupResult.InvalidCui ic -> result.isError(true)
                            .content("'" + ic.input() + "' is not a valid CUI: " + ic.reason() + ".").build();
                    case LookupResult.Unavailable u -> result.isError(true)
                            .content("The register is unavailable (" + u.reason() + "). Continue with the data printed on the document.").build();
                };
            }
            case AgentTools.SUBMIT -> submit(call, run, result);
            default -> result.isError(true).content("Unknown tool " + call.name()).build();
        };
    }

    private ToolResultBlockParam submit(ToolUseBlock call, Run run, ToolResultBlockParam.Builder result) {
        run.submissions++;
        Invoice invoice;
        try {
            invoice = JSON.readValue(ObjectMappers.jsonMapper().writeValueAsString(call._input()), Invoice.class);
        } catch (Exception e) {
            run.trace("submit_invoice #" + run.submissions + " -> unreadable input: " + e.getMessage());
            return retryOrStop(run, result, "Your input could not be read: " + e.getMessage());
        }
        String xml = writer.write(invoice);
        ValidationReport report = validator.validateXml(xml);
        run.lastInvoice = invoice;
        run.lastXml = xml;
        run.lastReport = report;
        if (report.valid()) {
            run.finished = true;
            run.trace("submit_invoice #" + run.submissions + " -> valid (" + report.rulesChecked() + " rules)");
            return result.content("Accepted. The UBL passed all " + report.rulesChecked() + " checks.").build();
        }
        List<Violation> fatal = report.fatal();
        run.trace("submit_invoice #" + run.submissions + " -> " + fatal.size() + " error(s): "
                + fatal.stream().map(Violation::ruleId).distinct().collect(Collectors.joining(", ")));
        String errors = fatal.stream().map(v -> "- " + v).collect(Collectors.joining("\n"));
        return retryOrStop(run, result, "Validation failed with " + fatal.size() + " error(s):\n" + errors);
    }

    private ToolResultBlockParam retryOrStop(Run run, ToolResultBlockParam.Builder result, String problem) {
        int retriesLeft = settings.maxRetries() - (run.submissions - 1);
        if (retriesLeft <= 0) {
            run.finished = true;
            return result.isError(true).content(problem + "\nNo attempts left.").build();
        }
        return result.isError(true).content(problem + "\nRe-read the document, fix these fields and call "
                + "submit_invoice again with the complete invoice. Attempts left: " + retriesLeft + ".").build();
    }

    private static Map<String, Object> companyView(CompanyInfo c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("cui", c.cui());
        m.put("name", c.name());
        m.put("vatRegistered", c.vatRegistered());
        m.put("vatId", c.vatId());
        m.put("eFacturaRegistered", c.eFacturaRegistered());
        m.put("inactive", c.inactive());
        m.put("registrationNumber", c.registrationNumber());
        m.put("address", c.address());
        m.put("source", c.source());
        m.put("asOf", c.asOf() == null ? null : c.asOf().toString());
        return m;
    }

    static String describe(LookupResult r) {
        return switch (r) {
            case LookupResult.Found f -> "found " + f.company().name()
                    + (f.company().vatRegistered() ? " (VAT payer" : " (not a VAT payer")
                    + (f.company().eFacturaRegistered() ? ", e-Factura)" : ")");
            case LookupResult.NotFound nf -> "not found";
            case LookupResult.InvalidCui ic -> "invalid CUI: " + ic.reason();
            case LookupResult.Unavailable u -> "register unavailable: " + u.reason();
        };
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(ToolUseBlock call) {
        Object v = call._input().convert(Map.class);
        return v == null ? Map.of() : (Map<String, Object>) v;
    }

    private static String toJson(Object o) {
        return JSON.writeValueAsString(o);
    }

    static String resource(String path) {
        try (InputStream in = InvoiceAgent.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Mutable state of one extraction. */
    private static final class Run {
        int modelCalls;
        int submissions;
        boolean finished;
        Invoice lastInvoice;
        String lastXml;
        ValidationReport lastReport;
        TokenUsage usage = TokenUsage.ZERO;
        double cost;
        long latencyMs;
        final List<String> trace = new ArrayList<>();

        void account(Message msg, long latency, String model) {
            modelCalls++;
            TokenUsage u = TokenUsage.of(msg.usage());
            usage = usage.plus(u);
            cost += Pricing.forModel(model).cost(u);
            latencyMs += latency;
            trace.add("model call " + modelCalls + ": " + u.input() + " in / " + u.output() + " out tokens"
                    + (u.cacheRead() > 0 ? ", " + u.cacheRead() + " from cache" : "") + ", " + latency + " ms");
        }

        void trace(String s) {
            trace.add("  " + s);
        }

        ExtractionResult error(String why) {
            return new ExtractionResult(ExtractionResult.Status.ERROR, lastInvoice, lastXml, lastReport,
                    submissions, modelCalls, usage, cost, latencyMs, trace, why);
        }

        ExtractionResult result() {
            ExtractionResult.Status status = lastReport == null ? ExtractionResult.Status.NO_SUBMISSION
                    : lastReport.valid() ? ExtractionResult.Status.VALID : ExtractionResult.Status.INVALID;
            return new ExtractionResult(status, lastInvoice, lastXml, lastReport, submissions, modelCalls,
                    usage, cost, latencyMs, trace, null);
        }
    }
}
