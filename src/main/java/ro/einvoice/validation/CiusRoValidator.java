package ro.einvoice.validation;

import ro.einvoice.model.Address;
import ro.einvoice.model.Invoice;
import ro.einvoice.model.InvoiceLine;
import ro.einvoice.model.InvoiceMath;
import ro.einvoice.model.InvoiceMath.VatKey;
import ro.einvoice.model.Party;
import ro.einvoice.model.Totals;
import ro.einvoice.model.VatCategory;
import ro.einvoice.model.VatSubtotal;
import ro.einvoice.ubl.Ubl;
import ro.einvoice.ubl.UblParseException;
import ro.einvoice.ubl.UblReader;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

import static ro.einvoice.validation.Violation.Severity.FATAL;

/**
 * Local validator for a documented subset of the EN 16931 business rules and the Romanian CIUS-RO rules.
 * <p>
 * It is fast, offline and explains each failure in words a model (or a person) can act on. It is not a
 * replacement for the official Schematron: before sending to SPV, run ANAF's own validator.
 * Rule ids starting with {@code BR-} are the official EN 16931 / CIUS-RO ids; ids starting with {@code RO-L}
 * are local checks written for this project from the CIUS-RO specification, without an official id.
 */
public final class CiusRoValidator {

    public enum Source { EN16931, CIUS_RO, LOCAL }

    /** A rule in the catalogue; {@code check} reports failures through the sink. */
    public record Rule(String id, Source source, String description, Check check) {
    }

    @FunctionalInterface
    public interface Check {
        void run(Invoice inv, Ctx ctx);
    }

    /** What a check sees besides the invoice. */
    public record Ctx(String customizationId, boolean paymentTerms, boolean invoicePeriod,
                      BiConsumer<String, String> fail) {
        void fail(String location, String message) {
            fail.accept(location, message);
        }
    }

    private static final BigDecimal CENT = new BigDecimal("0.01");
    private static final Set<String> RO_TYPE_CODES = Set.of("380", "384", "389", "751");
    private static final Set<String> RO_COUNTIES = Set.of(
            "AB", "AR", "AG", "BC", "BH", "BN", "BT", "BV", "BR", "BZ", "CS", "CL", "CJ", "CT", "CV", "DB", "DJ",
            "GL", "GR", "GJ", "HR", "HD", "IL", "IS", "IF", "MM", "MH", "MS", "NT", "OT", "PH", "SM", "SJ", "SB",
            "SV", "TR", "TM", "TL", "VS", "VL", "VN", "B");
    private static final Set<String> BUCHAREST_SECTORS =
            Set.of("SECTOR1", "SECTOR2", "SECTOR3", "SECTOR4", "SECTOR5", "SECTOR6");

    public static final List<Rule> RULES = List.of(
            // ---- EN 16931 core ----
            new Rule("BR-01", Source.EN16931, "An invoice shall have a specification identifier (BT-24).",
                    (inv, c) -> require(c, c.customizationId(), "BT-24", "CustomizationID is missing")),
            new Rule("BR-02", Source.EN16931, "An invoice shall have an invoice number (BT-1).",
                    (inv, c) -> require(c, inv.number(), "BT-1", "invoice number is missing")),
            new Rule("BR-03", Source.EN16931, "An invoice shall have an issue date (BT-2).",
                    (inv, c) -> require(c, inv.issueDate(), "BT-2", "issue date is missing or not YYYY-MM-DD")),
            new Rule("BR-04", Source.EN16931, "An invoice shall have a type code (BT-3).",
                    (inv, c) -> require(c, inv.typeCode(), "BT-3", "invoice type code is missing")),
            new Rule("BR-05", Source.EN16931, "An invoice shall have a currency code (BT-5).",
                    (inv, c) -> {
                        if (inv.currency() == null || !inv.currency().matches("[A-Z]{3}")) {
                            c.fail("BT-5", "currency must be an ISO 4217 code such as RON or EUR, got " + q(inv.currency()));
                        }
                    }),
            new Rule("BR-06", Source.EN16931, "An invoice shall contain the seller name (BT-27).",
                    (inv, c) -> require(c, inv.seller() == null ? null : inv.seller().name(), "BT-27", "seller name is missing")),
            new Rule("BR-07", Source.EN16931, "An invoice shall contain the buyer name (BT-44).",
                    (inv, c) -> require(c, inv.buyer() == null ? null : inv.buyer().name(), "BT-44", "buyer name is missing")),
            new Rule("BR-08", Source.EN16931, "An invoice shall contain the seller postal address (BG-5).",
                    (inv, c) -> require(c, inv.seller() == null ? null : inv.seller().address(), "BG-5", "seller address is missing")),
            new Rule("BR-09", Source.EN16931, "The seller postal address shall contain a country code (BT-40).",
                    (inv, c) -> countryCode(c, inv.seller(), "BT-40", "seller")),
            new Rule("BR-10", Source.EN16931, "An invoice shall contain the buyer postal address (BG-8).",
                    (inv, c) -> require(c, inv.buyer() == null ? null : inv.buyer().address(), "BG-8", "buyer address is missing")),
            new Rule("BR-11", Source.EN16931, "The buyer postal address shall contain a country code (BT-55).",
                    (inv, c) -> countryCode(c, inv.buyer(), "BT-55", "buyer")),
            new Rule("BR-16", Source.EN16931, "An invoice shall have at least one invoice line (BG-25).",
                    (inv, c) -> {
                        if (inv.lines().isEmpty()) {
                            c.fail("BG-25", "the invoice has no lines");
                        }
                    }),
            new Rule("BR-22", Source.EN16931, "Each invoice line shall have an invoiced quantity (BT-129).",
                    (inv, c) -> eachLine(inv, (i, l) -> require(c, l.quantity(), line(i, "BT-129"), "quantity is missing"))),
            new Rule("BR-23", Source.EN16931, "Each invoice line shall have a unit of measure code (BT-130).",
                    (inv, c) -> eachLine(inv, (i, l) -> require(c, l.unitCode(), line(i, "BT-130"),
                            "unit code is missing (UN/ECE rec 20, e.g. H87 piece, KGM kg, HUR hour, LTR litre, C62 unit)"))),
            new Rule("BR-24", Source.EN16931, "Each invoice line shall have a line net amount (BT-131).",
                    (inv, c) -> eachLine(inv, (i, l) -> require(c, l.netAmount(), line(i, "BT-131"), "line net amount is missing"))),
            new Rule("BR-25", Source.EN16931, "Each invoice line shall contain the item name (BT-153).",
                    (inv, c) -> eachLine(inv, (i, l) -> require(c, l.description(), line(i, "BT-153"), "item name is missing"))),
            new Rule("BR-26", Source.EN16931, "Each invoice line shall contain the item net price (BT-146).",
                    (inv, c) -> eachLine(inv, (i, l) -> require(c, l.unitPrice(), line(i, "BT-146"), "unit price is missing"))),
            new Rule("BR-27", Source.EN16931, "The item net price (BT-146) shall not be negative.",
                    (inv, c) -> eachLine(inv, (i, l) -> {
                        if (l.unitPrice() != null && l.unitPrice().signum() < 0) {
                            c.fail(line(i, "BT-146"), "unit price is negative (" + l.unitPrice() + "); put the sign on the quantity");
                        }
                    })),
            new Rule("BR-CO-04", Source.EN16931, "Each invoice line shall be categorised with a VAT category code (BT-151).",
                    (inv, c) -> eachLine(inv, (i, l) -> require(c, l.vatCategory(), line(i, "BT-151"),
                            "VAT category is missing (S standard, Z zero, E exempt, AE reverse charge, K intra-EU, G export, O out of scope)"))),
            new Rule("BR-CO-09", Source.EN16931, "VAT identifiers (BT-31, BT-48) shall start with an ISO 3166-1 alpha-2 country prefix.",
                    (inv, c) -> {
                        vatPrefix(c, inv.seller(), "BT-31");
                        vatPrefix(c, inv.buyer(), "BT-48");
                    }),
            new Rule("BR-CO-10", Source.EN16931, "Sum of invoice line net amounts (BT-106) = sum of BT-131.",
                    (inv, c) -> {
                        BigDecimal sum = sum(inv.lines().stream().map(InvoiceLine::netAmount));
                        BigDecimal stated = totals(inv).lineExtension();
                        if (sum != null && !same(sum, stated)) {
                            c.fail("BT-106", "sum of line net amounts is " + sum + " but the invoice states " + stated);
                        }
                    }),
            new Rule("BR-CO-13", Source.EN16931, "Total without VAT (BT-109) = BT-106 (no document allowances or charges in this profile).",
                    (inv, c) -> {
                        Totals t = totals(inv);
                        if (t.lineExtension() != null && !same(t.lineExtension(), t.taxExclusive())) {
                            c.fail("BT-109", "total without VAT should be " + t.lineExtension() + ", got " + t.taxExclusive());
                        }
                    }),
            new Rule("BR-CO-14", Source.EN16931, "Invoice total VAT (BT-110) = sum of VAT category tax amounts (BT-117).",
                    (inv, c) -> {
                        BigDecimal sum = sum(inv.vatBreakdown().stream().map(VatSubtotal::taxAmount));
                        if (sum != null && !same(sum, totals(inv).vatAmount())) {
                            c.fail("BT-110", "VAT breakdown adds up to " + sum + " but total VAT is " + totals(inv).vatAmount());
                        }
                    }),
            new Rule("BR-CO-15", Source.EN16931, "Total with VAT (BT-112) = BT-109 + BT-110.",
                    (inv, c) -> {
                        Totals t = totals(inv);
                        if (t.taxExclusive() != null && t.vatAmount() != null
                                && !same(t.taxExclusive().add(t.vatAmount()), t.taxInclusive())) {
                            c.fail("BT-112", "total with VAT should be " + t.taxExclusive().add(t.vatAmount()) + ", got " + t.taxInclusive());
                        }
                    }),
            new Rule("BR-CO-16", Source.EN16931, "Amount due (BT-115) = BT-112 (no prepaid amount or rounding in this profile).",
                    (inv, c) -> {
                        Totals t = totals(inv);
                        if (t.taxInclusive() != null && !same(t.taxInclusive(), t.payable())) {
                            c.fail("BT-115", "amount due should be " + t.taxInclusive() + ", got " + t.payable());
                        }
                    }),
            new Rule("BR-CO-17", Source.EN16931, "VAT category tax amount (BT-117) = BT-116 x BT-119 / 100, rounded to 2 decimals.",
                    (inv, c) -> {
                        for (int i = 0; i < inv.vatBreakdown().size(); i++) {
                            VatSubtotal st = inv.vatBreakdown().get(i);
                            if (st.taxableAmount() == null) {
                                continue;
                            }
                            BigDecimal rate = st.rate() == null ? BigDecimal.ZERO : st.rate(); // category O has no rate
                            BigDecimal expected = InvoiceMath.vatOf(st.taxableAmount(), rate);
                            if (st.taxAmount() == null || expected.subtract(st.taxAmount()).abs().compareTo(CENT) > 0) {
                                c.fail("BG-23[" + (i + 1) + "]/BT-117", "VAT at " + rate + "% of " + st.taxableAmount()
                                        + " is " + expected + ", got " + st.taxAmount());
                            }
                        }
                    }),
            new Rule("BR-CO-18", Source.EN16931, "An invoice shall have at least one VAT breakdown group (BG-23).",
                    (inv, c) -> {
                        if (inv.vatBreakdown().isEmpty()) {
                            c.fail("BG-23", "the VAT breakdown is missing");
                        }
                    }),
            new Rule("BR-CO-26", Source.EN16931, "The seller shall have a VAT identifier (BT-31) or a legal registration identifier (BT-30).",
                    (inv, c) -> {
                        Party s = inv.seller();
                        if (s != null && blank(s.vatId()) && blank(s.companyId())) {
                            c.fail("BT-31", "seller has neither a VAT id nor a registration id (CUI)");
                        }
                    }),
            new Rule("BR-{S,Z,E,AE,K,G,O}-08", Source.EN16931,
                    "For each VAT category and rate, the taxable amount (BT-116) = sum of the line net amounts with that category and rate.",
                    (inv, c) -> {
                        Map<VatKey, BigDecimal> expected = InvoiceMath.taxableByKey(inv.lines());
                        for (var e : expected.entrySet()) {
                            VatSubtotal st = findSubtotal(inv, e.getKey());
                            String loc = "BG-23(" + e.getKey().category() + " " + e.getKey().rate() + "%)";
                            if (st == null) {
                                c.fail(loc, "no VAT breakdown row for category " + e.getKey().category() + " at "
                                        + e.getKey().rate() + "%; lines with it add up to " + InvoiceMath.money(e.getValue()));
                            } else if (!same(InvoiceMath.money(e.getValue()), st.taxableAmount())) {
                                c.fail(loc + "/BT-116", "taxable amount should be " + InvoiceMath.money(e.getValue())
                                        + " (sum of those lines), got " + st.taxableAmount());
                            }
                        }
                        Set<VatKey> seen = new HashSet<>();
                        for (VatSubtotal st : inv.vatBreakdown()) {
                            if (st.category() != null && !seen.add(VatKey.of(st.category(), st.rate()))) {
                                c.fail("BG-23(" + st.category() + " " + st.rate() + "%)", "more than one VAT breakdown row for this category and rate");
                            }
                            if (st.category() != null && !expected.containsKey(VatKey.of(st.category(), st.rate()))) {
                                c.fail("BG-23(" + st.category() + " " + st.rate() + "%)", "VAT breakdown row has no invoice lines with that category and rate");
                            }
                        }
                    }),
            new Rule("BR-S-05", Source.EN16931, "A line with VAT category S shall have a VAT rate greater than zero.",
                    (inv, c) -> eachLine(inv, (i, l) -> {
                        if (l.vatCategory() == VatCategory.S && (l.vatRate() == null || l.vatRate().signum() <= 0)) {
                            c.fail(line(i, "BT-152"), "standard-rated line needs a rate > 0 (Romania: 21 or 11), got " + l.vatRate());
                        }
                    })),
            new Rule("BR-{Z,E,AE,K,G}-05", Source.EN16931, "A line with VAT category Z, E, AE, K or G shall have a VAT rate of 0.",
                    (inv, c) -> eachLine(inv, (i, l) -> {
                        if (l.vatCategory() != null && l.vatCategory().requiresZeroRate()
                                && l.vatRate() != null && l.vatRate().signum() != 0) {
                            c.fail(line(i, "BT-152") + "(" + l.vatCategory() + ")", "category " + l.vatCategory() + " (" + l.vatCategory().label()
                                    + ") must have rate 0, got " + l.vatRate());
                        }
                    })),
            new Rule("BR-S-02", Source.EN16931, "An invoice with a standard-rated (S) line shall contain the seller VAT identifier (BT-31).",
                    (inv, c) -> {
                        if (has(inv, EnumSet.of(VatCategory.S)) && (inv.seller() == null || blank(inv.seller().vatId()))) {
                            c.fail("BT-31", "VAT is charged but the seller has no VAT identifier; a seller who is not VAT "
                                    + "registered cannot charge VAT (check the registry)");
                        }
                    }),
            new Rule("BR-AE-02", Source.EN16931, "A reverse-charge (AE) invoice shall contain the seller VAT id and the buyer VAT id or legal id.",
                    (inv, c) -> {
                        if (has(inv, EnumSet.of(VatCategory.AE))) {
                            if (inv.seller() == null || blank(inv.seller().vatId())) {
                                c.fail("BT-31", "reverse charge needs the seller VAT identifier");
                            }
                            if (inv.buyer() == null || (blank(inv.buyer().vatId()) && blank(inv.buyer().companyId()))) {
                                c.fail("BT-48", "reverse charge needs the buyer VAT identifier or registration id");
                            }
                        }
                    }),
            new Rule("BR-K-02", Source.EN16931, "An intra-community supply (K) shall contain the seller VAT id and the buyer VAT id.",
                    (inv, c) -> {
                        if (has(inv, EnumSet.of(VatCategory.K))) {
                            if (inv.seller() == null || blank(inv.seller().vatId())) {
                                c.fail("BT-31", "intra-community supply needs the seller VAT identifier");
                            }
                            if (inv.buyer() == null || blank(inv.buyer().vatId())) {
                                c.fail("BT-48", "intra-community supply needs the buyer's EU VAT identifier");
                            }
                        }
                    }),
            new Rule("BR-{E,AE,K,G,O}-10", Source.EN16931,
                    "A VAT breakdown row with category E, AE, K, G or O shall have an exemption reason code (BT-121) or text (BT-120).",
                    (inv, c) -> {
                        for (VatSubtotal st : inv.vatBreakdown()) {
                            if (st.category() != null && st.category().requiresExemptionReason()
                                    && blank(st.exemptionReasonCode()) && blank(st.exemptionReason())) {
                                c.fail("BG-23(" + st.category() + ")/BT-121", "category " + st.category()
                                        + " needs an exemption reason, e.g. " + exampleVatex(st.category()));
                            }
                        }
                    }),
            new Rule("BR-CO-25", Source.EN16931, "If the amount due (BT-115) is positive, the payment due date (BT-9) or the payment terms (BT-20) shall be present.",
                    (inv, c) -> {
                        BigDecimal due = totals(inv).payable();
                        if (due != null && due.signum() > 0 && inv.dueDate() == null && !c.paymentTerms()) {
                            c.fail("BT-9", "an amount is due, so the payment due date is required (look for 'scadență', 'termen de plată', 'due')");
                        }
                    }),
            new Rule("BR-IC-11", Source.EN16931, "An intra-community supply (K) shall have the actual delivery date (BT-72) or an invoicing period (BG-14).",
                    (inv, c) -> {
                        if (has(inv, EnumSet.of(VatCategory.K)) && !c.invoicePeriod()
                                && (inv.delivery() == null || inv.delivery().date() == null)) {
                            c.fail("BT-72", "intra-community supply needs the delivery date (use the date printed, or the issue date if the document says delivery on issue)");
                        }
                    }),
            new Rule("BR-IC-12", Source.EN16931, "An intra-community supply (K) shall have the deliver-to country code (BT-80).",
                    (inv, c) -> {
                        if (has(inv, EnumSet.of(VatCategory.K)) && (inv.delivery() == null || blank(inv.delivery().countryCode()))) {
                            c.fail("BT-80", "intra-community supply needs the country the goods or services were delivered to");
                        }
                    }),
            new Rule("BR-O-02", Source.EN16931, "An invoice with a line outside the scope of VAT (O) shall not contain the seller VAT id (BT-31) or the buyer VAT id (BT-48).",
                    (inv, c) -> {
                        if (has(inv, EnumSet.of(VatCategory.O))) {
                            if (inv.seller() != null && !blank(inv.seller().vatId())) {
                                c.fail("BT-31", "a seller outside the scope of VAT cannot show a VAT identifier");
                            }
                            if (inv.buyer() != null && !blank(inv.buyer().vatId())) {
                                c.fail("BT-48", "with category O the buyer VAT id must be empty; give the buyer's CUI digits as its companyId instead");
                            }
                        }
                    }),
            // ---- CIUS-RO ----
            new Rule("BR-RO-100", Source.CIUS_RO,
                    "If a Romanian address is in Bucharest (RO-B), the city (BT-37, BT-52) shall be SECTOR1 to SECTOR6.",
                    (inv, c) -> {
                        sector(c, inv.seller(), "BT-37");
                        sector(c, inv.buyer(), "BT-52");
                    }),
            new Rule("BR-RO-210", Source.CIUS_RO, "If there is a delivery address (BG-15), its country subdivision (BT-79) shall be given; here it is the buyer's address.",
                    (inv, c) -> {
                        if (inv.delivery() != null && inv.delivery().countryCode() != null
                                && (inv.buyer() == null || inv.buyer().address() == null || blank(inv.buyer().address().subdivision()))) {
                            c.fail("BT-79", "goods are delivered to the buyer, so the buyer's region is required as an ISO 3166-2 code "
                                    + "(e.g. DE-BW Baden-Württemberg, FR-69 Rhône, HU-GS Győr-Moson-Sopron)");
                        }
                    }),
            new Rule("RO-L01", Source.LOCAL, "The specification identifier (BT-24) shall be the CIUS-RO 1.0.1 identifier.",
                    (inv, c) -> {
                        if (c.customizationId() != null && !Ubl.CIUS_RO_CUSTOMIZATION.equals(c.customizationId())) {
                            c.fail("BT-24", "expected " + Ubl.CIUS_RO_CUSTOMIZATION + ", got " + c.customizationId());
                        }
                    }),
            new Rule("RO-L02", Source.LOCAL, "A Romanian address shall carry its county as an ISO 3166-2:RO code (BT-39, BT-54), e.g. RO-CJ.",
                    (inv, c) -> {
                        county(c, inv.seller(), "BT-39");
                        county(c, inv.buyer(), "BT-54");
                    }),
            new Rule("RO-L03", Source.LOCAL, "The invoice type code (BT-3) shall be one CIUS-RO accepts for an Invoice: 380, 384, 389 or 751.",
                    (inv, c) -> {
                        if (inv.typeCode() != null && !RO_TYPE_CODES.contains(inv.typeCode())) {
                            c.fail("BT-3", "type code " + inv.typeCode() + " is not accepted; use 380 for a commercial invoice");
                        }
                    }),
            new Rule("RO-L04", Source.LOCAL, "If the invoice currency is not RON, the VAT accounting currency (BT-6) shall be RON and the VAT total in RON (BT-111) shall be given.",
                    (inv, c) -> {
                        if (inv.currency() != null && !"RON".equals(inv.currency())) {
                            if (!"RON".equals(inv.taxCurrency())) {
                                c.fail("BT-6", "invoice is in " + inv.currency() + ", so the VAT accounting currency must be RON");
                            }
                            if (totals(inv).vatAmountTaxCurrency() == null) {
                                c.fail("BT-111", "the VAT total in RON is missing (use the exchange rate printed on the invoice)");
                            }
                        }
                    }),
            new Rule("RO-L05", Source.LOCAL, "A Romanian VAT id or CUI (BT-31, BT-30, BT-48, BT-47) shall have a valid check digit.",
                    (inv, c) -> {
                        cui(c, inv.seller(), "seller");
                        cui(c, inv.buyer(), "buyer");
                    }),
            new Rule("RO-L06", Source.LOCAL, "The invoice number (BT-1) shall contain at least one digit.",
                    (inv, c) -> {
                        if (inv.number() != null && !inv.number().matches(".*\\d.*")) {
                            c.fail("BT-1", "invoice number " + q(inv.number()) + " has no digit");
                        }
                    }),
            new Rule("RO-L07", Source.LOCAL, "The line net amount (BT-131) = quantity (BT-129) x item net price (BT-146), +/- 0.01.",
                    (inv, c) -> eachLine(inv, (i, l) -> {
                        if (l.quantity() == null || l.unitPrice() == null || l.netAmount() == null) {
                            return;
                        }
                        BigDecimal expected = InvoiceMath.money(l.quantity().multiply(l.unitPrice()));
                        if (expected.subtract(l.netAmount()).abs().compareTo(CENT) > 0) {
                            c.fail(line(i, "BT-131"), l.quantity() + " x " + l.unitPrice() + " = " + expected
                                    + ", but the line amount is " + l.netAmount());
                        }
                    }))
    );

    /** Validates UBL XML. A document that cannot be read gives a single fatal XML-01 violation. */
    public ValidationReport validateXml(String xml) {
        try {
            return validate(new UblReader().read(xml));
        } catch (UblParseException e) {
            return new ValidationReport(List.of(new Violation("XML-01", FATAL, "/", e.getMessage())), 1);
        }
    }

    public ValidationReport validate(UblReader.Parsed parsed) {
        List<Violation> out = new ArrayList<>();
        for (String problem : parsed.problems()) {
            out.add(new Violation("XML-02", FATAL, "/", problem));
        }
        for (Rule rule : RULES) {
            var ctx = new Ctx(parsed.customizationId(), parsed.paymentTerms(), parsed.invoicePeriod(),
                    (loc, msg) -> out.add(new Violation(ruleId(rule, loc), FATAL, loc, msg)));
            rule.check().run(parsed.invoice(), ctx);
        }
        return new ValidationReport(out, RULES.size());
    }

    // ---- helpers ----

    /** Rules that cover several categories report the concrete id, e.g. BR-AE-08. */
    private static String ruleId(Rule rule, String location) {
        if (!rule.id().contains("{")) {
            return rule.id();
        }
        for (VatCategory cat : VatCategory.values()) {
            if (location.contains("(" + cat.name() + " ") || location.contains("(" + cat.name() + ")")) {
                return rule.id().replaceAll("\\{.*}", cat.name());
            }
        }
        return rule.id();
    }

    private static void require(Ctx c, Object value, String location, String message) {
        if (value == null || (value instanceof String s && s.isBlank())) {
            c.fail(location, message);
        }
    }

    private static void eachLine(Invoice inv, BiConsumer<Integer, InvoiceLine> f) {
        for (int i = 0; i < inv.lines().size(); i++) {
            f.accept(i + 1, inv.lines().get(i));
        }
    }

    private static String line(int i, String bt) {
        return "InvoiceLine[" + i + "]/" + bt;
    }

    private static Totals totals(Invoice inv) {
        return inv.totals() == null ? new Totals(null, null, null, null, null, null) : inv.totals();
    }

    private static BigDecimal sum(Stream<BigDecimal> values) {
        List<BigDecimal> list = values.toList();
        if (list.isEmpty() || list.contains(null)) {
            return null;
        }
        return InvoiceMath.money(list.stream().reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    private static boolean same(BigDecimal a, BigDecimal b) {
        return a != null && b != null && a.compareTo(b) == 0;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String q(String s) {
        return s == null ? "nothing" : "'" + s + "'";
    }

    private static boolean has(Invoice inv, Set<VatCategory> cats) {
        return inv.lines().stream().map(InvoiceLine::vatCategory).filter(Objects::nonNull).anyMatch(cats::contains);
    }

    private static VatSubtotal findSubtotal(Invoice inv, VatKey key) {
        return inv.vatBreakdown().stream()
                .filter(st -> st.category() != null && VatKey.of(st.category(), st.rate()).equals(key))
                .findFirst().orElse(null);
    }

    private static String exampleVatex(VatCategory cat) {
        return switch (cat) {
            case AE -> "VATEX-EU-AE (taxare inversa)";
            case K -> "VATEX-EU-IC (intra-community supply)";
            case G -> "VATEX-EU-G (export)";
            case E -> "the article of the Fiscal Code, e.g. 'Scutit conform art. 292'";
            case O -> "VATEX-EU-O";
            default -> "a VATEX code";
        };
    }

    private static void countryCode(Ctx c, Party p, String bt, String who) {
        Address a = p == null ? null : p.address();
        if (a == null || a.countryCode() == null || !a.countryCode().matches("[A-Z]{2}")) {
            c.fail(bt, who + " country code is missing or not ISO 3166-1 alpha-2 (e.g. RO, DE)");
        }
    }

    private static void vatPrefix(Ctx c, Party p, String bt) {
        if (p != null && !blank(p.vatId()) && !p.vatId().matches("[A-Z]{2}[A-Z0-9+*.]{2,13}")) {
            c.fail(bt, "VAT identifier " + q(p.vatId()) + " must start with the country prefix, e.g. RO12345678");
        }
    }

    private static void sector(Ctx c, Party p, String bt) {
        if (p == null || !p.isRomanian() || p.address() == null || !"RO-B".equals(p.address().subdivision())) {
            return;
        }
        String city = p.address().city() == null ? "" : p.address().city();
        if (!BUCHAREST_SECTORS.contains(city)) {
            c.fail(bt, "a Bucharest address needs the city written as SECTOR1..SECTOR6, got " + q(p.address().city()));
        }
    }

    private static void county(Ctx c, Party p, String bt) {
        if (p == null || !p.isRomanian() || p.address() == null) {
            return;
        }
        String sub = p.address().subdivision();
        if (sub == null || !sub.startsWith("RO-") || !RO_COUNTIES.contains(sub.substring(3))) {
            c.fail(bt, "Romanian county must be an ISO 3166-2:RO code such as RO-CJ, RO-IS or RO-B, got " + q(sub));
        }
    }

    private static void cui(Ctx c, Party p, String who) {
        if (p == null || !p.isRomanian()) {
            return;
        }
        if (!blank(p.vatId()) && p.vatId().startsWith("RO") && !RomanianCui.isValid(p.vatId())) {
            c.fail(who.equals("seller") ? "BT-31" : "BT-48", who + " VAT id " + q(p.vatId()) + " fails the CUI check digit");
        }
        if (!blank(p.companyId()) && p.companyId().matches("(RO)?\\d{2,10}") && !RomanianCui.isValid(p.companyId())) {
            c.fail(who.equals("seller") ? "BT-30" : "BT-47", who + " CUI " + q(p.companyId()) + " fails the check digit");
        }
    }
}
