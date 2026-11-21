package ro.einvoice.agent;

import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.Tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The two client tools the extraction agent can call. The {@code submit_invoice} schema mirrors
 * {@link ro.einvoice.model.Invoice} one to one, so the tool input deserialises straight into the record.
 * Schemas are strict-mode compatible: every property required, optional ones nullable, no extra properties.
 */
public final class AgentTools {

    public static final String LOOKUP = "lookup_company";
    public static final String SUBMIT = "submit_invoice";

    private AgentTools() {
    }

    public static List<Tool> all(boolean strict) {
        return List.of(lookup(strict), submit(strict));
    }

    static Tool lookup(boolean strict) {
        var schema = object(Map.of("cui", string("Romanian fiscal code (CUI/CIF) as printed, with or without the RO prefix")));
        return tool(LOOKUP, """
                Look up a Romanian company in ANAF's public register by its fiscal code (CUI). Returns the registered \
                name, registered office address (county as ISO 3166-2:RO, Bucharest as SECTOR1-6), whether it is \
                VAT registered (then its VAT id is RO + CUI) and whether it is in the RO e-Factura register. \
                Call it for every Romanian CUI on the document before submitting; call several in parallel.""",
                schema, strict);
    }

    static Tool submit(boolean strict) {
        return tool(SUBMIT, """
                Submit the extracted invoice. The server converts it to CIUS-RO UBL 2.1 XML and validates it against \
                the EN 16931 and CIUS-RO business rules. If validation fails, the result lists each broken rule; fix \
                those fields and call submit_invoice again with the complete corrected invoice. \
                All amounts are numbers with a dot as decimal separator, in the invoice currency.""",
                invoiceSchema(), strict);
    }

    public static Map<String, Object> invoiceSchema() {
        Map<String, Object> address = object(ordered(
                "street", nullableString("Street and number"),
                "city", nullableString("City; for Bucharest use SECTOR1..SECTOR6"),
                "subdivision", nullableString("ISO 3166-2 subdivision, e.g. RO-CJ, RO-IS, RO-B (Bucharest); null outside Romania if unknown"),
                "postalCode", nullableString("Postal code"),
                "countryCode", string("ISO 3166-1 alpha-2 country code, e.g. RO, DE")));
        Map<String, Object> party = object(ordered(
                "name", string("Registered company name"),
                "vatId", nullableString("VAT id with country prefix (RO12345678, DE123456789); null if the party is not VAT registered"),
                "companyId", nullableString("CUI without prefix if not VAT registered, otherwise the trade register number (J12/345/2020) or null"),
                "address", address));
        Map<String, Object> line = object(ordered(
                "description", string("Item name as written"),
                "quantity", number("Invoiced quantity"),
                "unitCode", string("UN/ECE rec 20 unit code: H87 piece (buc), KGM kg, HUR hour (ore), LTR litre, MTR metre, MTK m2, MTQ m3, TNE tonne, C62 one/service, DAY day, MON month"),
                "unitPrice", number("Net unit price, without VAT"),
                "netAmount", number("Line net amount without VAT"),
                "vatCategory", enumeration(List.of("S", "Z", "E", "AE", "K", "G", "O"),
                        "S standard rate, Z zero rated, E exempt, AE reverse charge (taxare inversa), K intra-EU supply, G export, O outside scope"),
                "vatRate", nullableNumber("VAT rate in percent: 21 or 11 for S in Romania since 2025-08-01; 0 for Z, E, AE, K, G; null for O")));
        Map<String, Object> subtotal = object(ordered(
                "category", enumeration(List.of("S", "Z", "E", "AE", "K", "G", "O"), "VAT category"),
                "rate", number("VAT rate in percent"),
                "taxableAmount", number("Taxable amount for this category and rate"),
                "taxAmount", number("VAT amount for this category and rate"),
                "exemptionReasonCode", nullableString("VATEX code for E/AE/K/G/O, e.g. VATEX-EU-AE, VATEX-EU-IC, VATEX-EU-G"),
                "exemptionReason", nullableString("Exemption reason as printed, e.g. 'Taxare inversa conform art. 331 Cod fiscal'")));
        Map<String, Object> totals = object(ordered(
                "lineExtension", number("Sum of line net amounts"),
                "taxExclusive", number("Total without VAT"),
                "vatAmount", number("Total VAT in the invoice currency"),
                "taxInclusive", number("Total with VAT"),
                "payable", number("Amount due"),
                "vatAmountTaxCurrency", nullableNumber("Total VAT in RON when the invoice currency is not RON (as printed, or VAT x printed exchange rate); else null")));
        return object(ordered(
                "number", string("Invoice number with its series, exactly as printed, e.g. 'FCT-2026-0042' or 'ABC 0042'"),
                "issueDate", string("Issue date, YYYY-MM-DD"),
                "dueDate", nullableString("Due date, YYYY-MM-DD, or null"),
                "typeCode", string("380 commercial invoice (default), 384 corrected invoice, 389 self-billed, 751 invoice information"),
                "currency", string("ISO 4217 invoice currency, e.g. RON, EUR"),
                "taxCurrency", nullableString("RON when the invoice currency is not RON, else null"),
                "seller", party,
                "buyer", party,
                "lines", array(line),
                "vatBreakdown", array(subtotal),
                "totals", totals,
                "note", nullableString("Free-text note printed on the invoice, or null"),
                "delivery", nullableObject(ordered(
                        "date", nullableString("Actual delivery date YYYY-MM-DD"),
                        "countryCode", nullableString("Deliver-to country, ISO 3166-1 alpha-2")),
                        "Required for intra-EU supplies (category K); otherwise null")));
    }

    // ---- schema helpers ----

    private static Tool tool(String name, String description, Map<String, Object> schema, boolean strict) {
        @SuppressWarnings("unchecked")
        Map<String, Object> props = (Map<String, Object>) schema.get("properties");
        Map<String, JsonValue> jsonProps = new LinkedHashMap<>();
        props.forEach((k, v) -> jsonProps.put(k, JsonValue.from(v)));
        var builder = Tool.builder()
                .name(name)
                .description(description)
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder().putAllAdditionalProperties(jsonProps).build())
                        .required(new ArrayList<>(props.keySet()))
                        .putAdditionalProperty("additionalProperties", JsonValue.from(false))
                        .build());
        if (strict) {
            builder.strict(true);
        }
        return builder.build();
    }

    private static Map<String, Object> ordered(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    private static Map<String, Object> object(Map<String, Object> properties) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "object");
        m.put("properties", properties);
        m.put("required", new ArrayList<>(properties.keySet()));
        m.put("additionalProperties", false);
        return m;
    }

    private static Map<String, Object> nullableObject(Map<String, Object> properties, String d) {
        Map<String, Object> m = object(properties);
        m.put("type", List.of("object", "null"));
        m.put("description", d);
        return m;
    }

    private static Map<String, Object> array(Map<String, Object> items) {
        return ordered("type", "array", "items", items);
    }

    private static Map<String, Object> string(String d) {
        return ordered("type", "string", "description", d);
    }

    private static Map<String, Object> nullableString(String d) {
        return ordered("type", List.of("string", "null"), "description", d);
    }

    private static Map<String, Object> number(String d) {
        return ordered("type", "number", "description", d);
    }

    private static Map<String, Object> nullableNumber(String d) {
        return ordered("type", List.of("number", "null"), "description", d);
    }

    private static Map<String, Object> enumeration(List<String> values, String d) {
        return ordered("type", "string", "enum", values, "description", d);
    }
}
