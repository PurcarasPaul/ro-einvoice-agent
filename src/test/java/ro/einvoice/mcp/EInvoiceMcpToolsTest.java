package ro.einvoice.mcp;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EInvoiceMcpToolsTest {

    @Test
    void aMissingFileIsReportedInsteadOfBeingExtractedAsInvoiceText() {
        var tools = new EInvoiceMcpTools(new EInvoiceProperties(null, null, "fixture", "eval/golden/companies.json"));
        assertThat(tools.extractInvoice("no/such/invoice.PDF", null)).contains("ERROR").contains("File not found");
    }
}
