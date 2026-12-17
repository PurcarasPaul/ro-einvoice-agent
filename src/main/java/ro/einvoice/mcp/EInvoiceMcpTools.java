package ro.einvoice.mcp;

import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;
import ro.einvoice.agent.AgentSettings;
import ro.einvoice.agent.DocumentInput;
import ro.einvoice.agent.ExtractionResult;
import ro.einvoice.agent.InvoiceAgent;
import ro.einvoice.agent.LiveClaudeGateway;
import ro.einvoice.registry.AnafCompanyRegistry;
import ro.einvoice.registry.CompanyRegistry;
import ro.einvoice.registry.FixtureCompanyRegistry;
import ro.einvoice.registry.LookupResult;
import ro.einvoice.validation.AnafOfficialValidator;
import ro.einvoice.validation.CiusRoValidator;
import ro.einvoice.validation.ValidationReport;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The three MCP tools. Each returns JSON text, so any MCP client (Claude Desktop, Claude Code, an IDE) can
 * show or reason over it.
 */
@Component
public class EInvoiceMcpTools {

    private static final JsonMapper JSON = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();

    private final EInvoiceProperties props;
    private final CompanyRegistry registry;
    private final CiusRoValidator validator = new CiusRoValidator();
    private final AnafOfficialValidator official = new AnafOfficialValidator(Duration.ofSeconds(2));

    public EInvoiceMcpTools(EInvoiceProperties props) {
        this.props = props;
        this.registry = "fixture".equals(props.registry())
                ? FixtureCompanyRegistry.load(Path.of(props.fixtures()))
                : new AnafCompanyRegistry();
    }

    @McpTool(name = "company_lookup", description = """
            Look up a Romanian company by fiscal code (CUI/CIF) in ANAF's public register: registered name, \
            address, VAT registration (VAT id = RO + CUI), RO e-Factura registration, inactive status. \
            Accepts the code with or without the RO prefix. Rate-limited to 1 request per second.""")
    public String companyLookup(@McpToolParam(description = "Romanian fiscal code, e.g. RO18547290 or 18547290") String cui) {
        LookupResult r = registry.lookup(cui);
        Map<String, Object> out = new LinkedHashMap<>();
        switch (r) {
            case LookupResult.Found f -> {
                out.put("status", "found");
                out.put("company", f.company());
                out.put("vatId", f.company().vatId());
            }
            case LookupResult.NotFound nf -> out.put("status", "not_found");
            case LookupResult.InvalidCui ic -> {
                out.put("status", "invalid_cui");
                out.put("reason", ic.reason());
            }
            case LookupResult.Unavailable u -> {
                out.put("status", "unavailable");
                out.put("reason", u.reason());
            }
        }
        return JSON.writeValueAsString(out);
    }

    @McpTool(name = "validate_invoice", description = """
            Validate a UBL 2.1 invoice XML against Romania's e-Factura rules: a documented subset of the EN 16931 \
            business rules and CIUS-RO, checked locally and explained in plain words. Set official=true to also \
            send it to ANAF's public validator (the official Schematron); do that only for test or own invoices.""")
    public String validateInvoice(
            @McpToolParam(description = "The UBL 2.1 Invoice XML") String ublXml,
            @McpToolParam(description = "Also ask ANAF's official validator", required = false) Boolean official) {
        ValidationReport report = validator.validateXml(ublXml);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("valid", report.valid());
        out.put("rulesChecked", report.rulesChecked());
        out.put("violations", report.violations());
        if (Boolean.TRUE.equals(official)) {
            out.put("anaf", this.official.validate(ublXml));
        }
        return JSON.writeValueAsString(out);
    }

    @McpTool(name = "extract_invoice", description = """
            Turn a supplier invoice (a PDF or text file path, or the invoice text itself) into validated CIUS-RO UBL \
            XML. Runs a Claude agent that reads the document, looks the parties up at ANAF, validates the result and \
            corrects itself (up to 2 retries). Needs ANTHROPIC_API_KEY in the server's environment. Returns the \
            status, the UBL XML, any remaining errors, and the cost of the run.""")
    public String extractInvoice(
            @McpToolParam(description = "Path to a .pdf or .txt invoice, or the invoice text") String source,
            @McpToolParam(description = "Optional path to write the UBL XML to", required = false) String outputPath) {
        Map<String, Object> out = new LinkedHashMap<>();
        try {
            Path p = looksLikePath(source) ? Path.of(source.strip()) : null;
            if (p != null && !Files.isRegularFile(p)) {
                throw new IllegalArgumentException("File not found: " + p);
            }
            DocumentInput doc = p != null ? DocumentInput.load(p) : DocumentInput.ofText("pasted-text", source);
            var settings = AgentSettings.defaults().withModel(props.model()).withEffort(props.effort());
            ExtractionResult r = new InvoiceAgent(LiveClaudeGateway.fromEnv(), registry, settings).extract(doc);
            out.put("status", r.status());
            out.put("submissions", r.submissions());
            out.put("modelCalls", r.modelCalls());
            out.put("costUsd", Math.round(r.costUsd() * 10000) / 10000.0);
            out.put("latencyMs", r.latencyMs());
            out.put("remainingErrors", r.report() == null ? null : r.report().fatal());
            out.put("trace", r.trace());
            if (r.error() != null) {
                out.put("error", r.error());
            }
            if (r.ublXml() != null && outputPath != null && !outputPath.isBlank()) {
                Files.writeString(Path.of(outputPath), r.ublXml(), StandardCharsets.UTF_8);
                out.put("writtenTo", outputPath);
            }
            out.put("ublXml", r.ublXml());
        } catch (Exception e) {
            out.put("status", "ERROR");
            out.put("error", e.getMessage());
        }
        return JSON.writeValueAsString(out);
    }

    private static boolean looksLikePath(String s) {
        String t = s.strip().toLowerCase(Locale.ROOT);
        return !t.contains("\n") && t.length() < 400 && (t.endsWith(".pdf") || t.endsWith(".txt"));
    }
}
