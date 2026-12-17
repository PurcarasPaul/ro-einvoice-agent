package ro.einvoice.ubl;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import ro.einvoice.model.Address;
import ro.einvoice.model.Invoice;
import ro.einvoice.model.InvoiceLine;
import ro.einvoice.model.Party;
import ro.einvoice.model.Totals;
import ro.einvoice.model.VatCategory;
import ro.einvoice.model.VatSubtotal;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static ro.einvoice.ubl.Ubl.NS_CAC;
import static ro.einvoice.ubl.Ubl.NS_CBC;

/**
 * Reads a UBL 2.1 Invoice back into the semantic model. Unknown elements are ignored; malformed values
 * become {@code null} plus a parse problem, so the validator can still report on the rest.
 * DTDs and external entities are disabled (the MCP tool accepts arbitrary XML).
 */
public final class UblReader {

    /**
     * Result of reading a UBL document. {@code paymentTerms} (BT-20) and {@code invoicePeriod} (BG-14) say whether
     * those elements are present: they satisfy BR-CO-25 and BR-IC-11 but are not part of the {@link Invoice} profile.
     */
    public record Parsed(String customizationId, Invoice invoice, boolean paymentTerms, boolean invoicePeriod,
                         List<String> problems) {
    }

    public Parsed read(String xml) {
        List<String> problems = new ArrayList<>();
        Element root;
        try {
            var dbf = DocumentBuilderFactory.newInstance();
            dbf.setNamespaceAware(true);
            dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            dbf.setXIncludeAware(false);
            dbf.setExpandEntityReferences(false);
            root = dbf.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)))
                    .getDocumentElement();
        } catch (Exception e) {
            throw new UblParseException("Not well-formed XML: " + e.getMessage(), e);
        }
        if (!"Invoice".equals(root.getLocalName()) || !Ubl.NS_INVOICE.equals(root.getNamespaceURI())) {
            throw new UblParseException("Root element must be the UBL 2.1 Invoice ({" + Ubl.NS_INVOICE + "}Invoice)", null);
        }
        var r = new R(problems);

        String currency = r.text(root, "DocumentCurrencyCode");
        String taxCurrency = r.text(root, "TaxCurrencyCode");

        List<VatSubtotal> breakdown = new ArrayList<>();
        BigDecimal vatTotal = null;
        BigDecimal vatTaxCurrency = null;
        for (Element tt : children(root, NS_CAC, "TaxTotal")) {
            Element amount = child(tt, NS_CBC, "TaxAmount").orElse(null);
            String amountCurrency = amount == null ? null : amount.getAttribute("currencyID");
            BigDecimal value = r.own(amount, "TaxTotal/TaxAmount");
            boolean isTaxCurrency = taxCurrency != null && !taxCurrency.equals(currency)
                    && taxCurrency.equals(amountCurrency) && children(tt, NS_CAC, "TaxSubtotal").isEmpty();
            if (isTaxCurrency) {
                vatTaxCurrency = value;
                continue;
            }
            vatTotal = value;
            for (Element st : children(tt, NS_CAC, "TaxSubtotal")) {
                Element cat = child(st, NS_CAC, "TaxCategory").orElse(null);
                breakdown.add(new VatSubtotal(
                        r.category(cat == null ? null : r.text(cat, "ID")),
                        r.decimal(cat, "Percent"),
                        r.decimal(st, "TaxableAmount"),
                        r.decimal(st, "TaxAmount"),
                        cat == null ? null : r.text(cat, "TaxExemptionReasonCode"),
                        cat == null ? null : r.text(cat, "TaxExemptionReason")));
            }
        }

        Totals totals = child(root, NS_CAC, "LegalMonetaryTotal")
                .map(lmt -> new Totals(
                        r.decimal(lmt, "LineExtensionAmount"),
                        r.decimal(lmt, "TaxExclusiveAmount"),
                        null,
                        r.decimal(lmt, "TaxInclusiveAmount"),
                        r.decimal(lmt, "PayableAmount"),
                        null))
                .orElse(new Totals(null, null, null, null, null, null));
        totals = new Totals(totals.lineExtension(), totals.taxExclusive(), vatTotal, totals.taxInclusive(),
                totals.payable(), vatTaxCurrency);

        List<InvoiceLine> lines = new ArrayList<>();
        for (Element il : children(root, NS_CAC, "InvoiceLine")) {
            Element item = child(il, NS_CAC, "Item").orElse(null);
            Element ctc = item == null ? null : child(item, NS_CAC, "ClassifiedTaxCategory").orElse(null);
            Element qty = child(il, NS_CBC, "InvoicedQuantity").orElse(null);
            Element price = child(il, NS_CAC, "Price").orElse(null);
            lines.add(new InvoiceLine(
                    item == null ? null : r.text(item, "Name"),
                    r.own(qty, "InvoicedQuantity"),
                    qty == null || qty.getAttribute("unitCode").isBlank() ? null : qty.getAttribute("unitCode"),
                    price == null ? null : r.decimal(price, "PriceAmount"),
                    r.decimal(il, "LineExtensionAmount"),
                    r.category(ctc == null ? null : r.text(ctc, "ID")),
                    ctc == null ? null : r.decimal(ctc, "Percent")));
        }

        Invoice invoice = new Invoice(
                r.text(root, "ID"),
                r.date(root, "IssueDate"),
                r.date(root, "DueDate"),
                r.text(root, "InvoiceTypeCode"),
                currency,
                taxCurrency,
                party(r, root, "AccountingSupplierParty"),
                party(r, root, "AccountingCustomerParty"),
                lines,
                breakdown,
                totals,
                r.text(root, "Note"),
                child(root, NS_CAC, "Delivery").map(d -> new Invoice.Delivery(
                        r.date(d, "ActualDeliveryDate"),
                        child(d, NS_CAC, "DeliveryLocation").flatMap(l -> child(l, NS_CAC, "Address"))
                                .flatMap(a -> child(a, NS_CAC, "Country")).map(c -> r.text(c, "IdentificationCode"))
                                .orElse(null))).orElse(null));
        return new Parsed(r.text(root, "CustomizationID"), invoice,
                child(root, NS_CAC, "PaymentTerms").map(t -> r.text(t, "Note")).isPresent(),
                child(root, NS_CAC, "InvoicePeriod")
                        .filter(p -> r.date(p, "StartDate") != null || r.date(p, "EndDate") != null).isPresent(),
                List.copyOf(problems));
    }

    private static Party party(R r, Element root, String wrapper) {
        Element party = child(root, NS_CAC, wrapper).flatMap(w -> child(w, NS_CAC, "Party")).orElse(null);
        if (party == null) {
            return null;
        }
        Address address = child(party, NS_CAC, "PostalAddress")
                .map(pa -> new Address(
                        r.text(pa, "StreetName"),
                        r.text(pa, "CityName"),
                        r.text(pa, "CountrySubentity"),
                        r.text(pa, "PostalZone"),
                        child(pa, NS_CAC, "Country").map(c -> r.text(c, "IdentificationCode")).orElse(null)))
                .orElse(null);
        String vatId = children(party, NS_CAC, "PartyTaxScheme").stream()
                // Another scheme (BT-32) holds a tax registration id, which is not a VAT identifier.
                .filter(pts -> child(pts, NS_CAC, "TaxScheme").map(ts -> "VAT".equals(r.text(ts, "ID"))).orElse(false))
                .map(pts -> r.text(pts, "CompanyID"))
                .filter(v -> v != null)
                .findFirst().orElse(null);
        Element ple = child(party, NS_CAC, "PartyLegalEntity").orElse(null);
        return new Party(
                ple == null ? null : r.text(ple, "RegistrationName"),
                vatId,
                ple == null ? null : r.text(ple, "CompanyID"),
                address);
    }

    static List<Element> children(Element parent, String ns, String local) {
        List<Element> out = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && local.equals(e.getLocalName()) && ns.equals(e.getNamespaceURI())) {
                out.add(e);
            }
        }
        return out;
    }

    static Optional<Element> child(Element parent, String ns, String local) {
        return children(parent, ns, local).stream().findFirst();
    }

    /** Value readers that record problems instead of throwing. */
    private record R(List<String> problems) {

        String text(Element parent, String cbc) {
            return child(parent, NS_CBC, cbc).map(e -> e.getTextContent().strip()).filter(s -> !s.isEmpty()).orElse(null);
        }

        /** The decimal in the cbc child {@code cbc} of {@code parent}. */
        BigDecimal decimal(Element parent, String cbc) {
            return parent == null ? null : parse(text(parent, cbc), cbc);
        }

        /** The decimal in the element's own text. */
        BigDecimal own(Element element, String label) {
            return element == null ? null : parse(element.getTextContent().strip(), label);
        }

        private BigDecimal parse(String raw, String cbc) {
            if (raw == null || raw.isEmpty()) {
                return null;
            }
            // xsd:decimal has no exponent; BigDecimal would accept "1E999999999" and the arithmetic would blow up.
            if (!raw.matches("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)")) {
                problems.add("Not a decimal number in " + cbc + ": '" + raw + "'");
                return null;
            }
            return new BigDecimal(raw);
        }

        LocalDate date(Element parent, String cbc) {
            String raw = text(parent, cbc);
            if (raw == null) {
                return null;
            }
            try {
                return LocalDate.parse(raw);
            } catch (Exception e) {
                problems.add("Not an ISO date (YYYY-MM-DD) in " + cbc + ": '" + raw + "'");
                return null;
            }
        }

        VatCategory category(String raw) {
            if (raw == null) {
                return null;
            }
            try {
                return VatCategory.valueOf(raw);
            } catch (IllegalArgumentException e) {
                problems.add("Unknown VAT category code '" + raw + "'");
                return null;
            }
        }
    }
}
