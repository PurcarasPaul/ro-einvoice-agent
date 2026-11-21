package ro.einvoice.mcp;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * MCP server settings ({@code einvoice.*} in application.yml or environment variables such as EINVOICE_MODEL).
 *
 * @param model    Claude model used by extract_invoice
 * @param effort   output effort for that model
 * @param registry {@code anaf} for the live register, {@code fixture} for the synthetic companies
 * @param fixtures path of the fixture file when registry is {@code fixture}
 */
@ConfigurationProperties("einvoice")
public record EInvoiceProperties(String model, String effort, String registry, String fixtures) {

    public EInvoiceProperties {
        model = model == null ? "claude-opus-5-5" : model;
        effort = effort == null ? "low" : effort;
        registry = registry == null ? "anaf" : registry;
    }
}
