package ro.einvoice.validation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import ro.einvoice.TestData;
import ro.einvoice.model.Address;
import ro.einvoice.model.Invoice;
import ro.einvoice.model.InvoiceLine;
import ro.einvoice.model.Party;
import ro.einvoice.model.Totals;
import ro.einvoice.ubl.UblReader;
import ro.einvoice.ubl.UblWriter;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;

class CiusRoValidatorTest {

    private final CiusRoValidator validator = new CiusRoValidator();
    private final UblWriter writer = new UblWriter();

    static List<Path> cases() {
        return TestData.caseDirs();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void everyGoldenInvoiceIsValid(Path caseDir) throws Exception {
        String xml = writer.write(TestData.expected(caseDir));
        Files.createDirectories(Path.of("target/golden-xml"));
        Files.writeString(Path.of("target/golden-xml", caseDir.getFileName() + ".xml"), xml);
        ValidationReport report = validator.validateXml(xml);
        assertThat(report.violations()).isEmpty();
    }

    @Test
    void writerOutputReadsBackToTheSameInvoice() {
        for (Path dir : TestData.caseDirs()) {
            Invoice inv = TestData.expected(dir);
            Invoice back = new UblReader().read(writer.write(inv)).invoice();
            assertThat(back.lines()).hasSameSizeAs(inv.lines());
            assertThat(back.number()).isEqualTo(inv.number());
            assertThat(back.seller().vatId()).isEqualTo(inv.seller().vatId());
            assertThat(back.totals().payable()).isEqualByComparingTo(inv.totals().payable());
        }
    }

    @Test
    void lineSumMismatchIsBrCo10() {
        assertBreaks(inv -> inv.withTotals(new Totals(inv.totals().lineExtension().add(BigDecimal.TEN),
                inv.totals().taxExclusive(), inv.totals().vatAmount(), inv.totals().taxInclusive(),
                inv.totals().payable(), null)), "BR-CO-10");
    }

    @Test
    void misreadLineAmountIsCaughtByQuantityTimesPrice() {
        assertBreaks(inv -> {
            List<InvoiceLine> lines = new ArrayList<>(inv.lines());
            InvoiceLine l = lines.getFirst();
            lines.set(0, new InvoiceLine(l.description(), l.quantity(), l.unitCode(), l.unitPrice(),
                    l.netAmount().add(new BigDecimal("90")), l.vatCategory(), l.vatRate()));
            return inv.withLines(lines);
        }, "RO-L07", "BR-CO-10", "BR-S-08");
    }

    @Test
    void bucharestNeedsASector() {
        Invoice inv = TestData.expected("case-03"); // seller in Bucharest, Sector 3
        Party s = inv.seller();
        Address a = s.address();
        Party bad = new Party(s.name(), s.vatId(), s.companyId(),
                new Address(a.street(), "București", a.subdivision(), a.postalCode(), a.countryCode()));
        assertThat(ids(inv.withSeller(bad))).contains("BR-RO-100");
    }

    @Test
    void countyMustBeIso31662() {
        Invoice inv = TestData.expected("case-01");
        Party s = inv.seller();
        Address a = s.address();
        Party bad = new Party(s.name(), s.vatId(), s.companyId(),
                new Address(a.street(), a.city(), "Cluj", a.postalCode(), a.countryCode()));
        assertThat(ids(inv.withSeller(bad))).contains("RO-L02");
    }

    @Test
    void cuiTypoIsCaughtByTheCheckDigit() {
        Invoice inv = TestData.expected("case-01");
        Party s = inv.seller();
        String typo = s.vatId().substring(0, s.vatId().length() - 1) + "9";
        assertThat(ids(inv.withSeller(new Party(s.name(), typo, s.companyId(), s.address())))).contains("RO-L05");
    }

    @Test
    void vatChargedBySellerWithoutVatIdIsBrS02() {
        Invoice inv = TestData.expected("case-01");
        Party s = inv.seller();
        assertThat(ids(inv.withSeller(new Party(s.name(), null, "9100001233", s.address())))).contains("BR-S-02");
    }

    @Test
    void reverseChargeWithoutExemptionCodeIsBrAe10() {
        Invoice inv = TestData.expected("case-07");
        var rows = inv.vatBreakdown().stream()
                .map(r -> new ro.einvoice.model.VatSubtotal(r.category(), r.rate(), r.taxableAmount(), r.taxAmount(), null, null))
                .toList();
        Invoice bad = inv.withVatBreakdown(rows);
        assertThat(ids(bad)).contains("BR-AE-10");
    }

    @Test
    void foreignCurrencyNeedsVatInRon() {
        Invoice inv = TestData.expected("case-13");
        Invoice bad = inv.withTaxCurrency(null);
        assertThat(ids(bad)).contains("RO-L04");
    }

    @Test
    void doctypeIsRejected() {
        String xxe = "<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]>"
                + "<Invoice xmlns=\"urn:oasis:names:specification:ubl:schema:xsd:Invoice-2\">&e;</Invoice>";
        ValidationReport r = validator.validateXml(xxe);
        assertThat(r.valid()).isFalse();
        assertThat(r.violations().getFirst().ruleId()).isEqualTo("XML-01");
    }

    @Test
    void ruleIdsAreUnique() {
        assertThat(CiusRoValidator.RULES.stream().map(CiusRoValidator.Rule::id).distinct().count())
                .isEqualTo(CiusRoValidator.RULES.size());
    }

    @Test
    void aUnitPriceWithMoreThanTwoDecimalsIsNotRounded() {
        Invoice inv = TestData.expected("case-01");
        List<InvoiceLine> lines = new ArrayList<>(inv.lines());
        InvoiceLine l = lines.getFirst();
        BigDecimal price = l.netAmount().movePointLeft(4);       // e.g. energy at 0.15588 RON, 10000 units
        lines.set(0, new InvoiceLine(l.description(), new BigDecimal("10000"), l.unitCode(), price, l.netAmount(),
                l.vatCategory(), l.vatRate()));
        String xml = writer.write(inv.withLines(lines));
        assertThat(new UblReader().read(xml).invoice().lines().getFirst().unitPrice()).isEqualByComparingTo(price);
        assertThat(validator.validateXml(xml).violations()).isEmpty();
    }

    @Test
    void aSecondBreakdownRowForTheSameRateCannotAddVat() {
        Invoice inv = TestData.expected("case-01");
        var first = inv.vatBreakdown().getFirst();
        BigDecimal base = new BigDecimal("1000.00");
        BigDecimal extra = ro.einvoice.model.InvoiceMath.vatOf(base, first.rate());
        var rows = new ArrayList<>(inv.vatBreakdown());
        rows.add(new ro.einvoice.model.VatSubtotal(first.category(), first.rate(), base, extra, null, null));
        assertThat(ids(withExtraVat(inv.withVatBreakdown(rows), extra))).containsExactly("BR-S-08");
    }

    @Test
    void vatOnARowOutsideTheScopeOfVatIsBrCo17() {
        Invoice inv = TestData.expected("case-06"); // seller not VAT registered, category O
        BigDecimal extra = new BigDecimal("50.00");
        var rows = inv.vatBreakdown().stream().map(r -> new ro.einvoice.model.VatSubtotal(r.category(), r.rate(),
                r.taxableAmount(), extra, r.exemptionReasonCode(), r.exemptionReason())).toList();
        assertThat(ids(withExtraVat(inv.withVatBreakdown(rows), extra))).containsExactly("BR-CO-17");
    }

    /** Raises the totals by {@code vat} so that only the breakdown itself is wrong. */
    private static Invoice withExtraVat(Invoice inv, BigDecimal vat) {
        Totals t = inv.totals();
        return inv.withTotals(new Totals(t.lineExtension(), t.taxExclusive(), t.vatAmount().add(vat),
                t.taxInclusive().add(vat), t.payable().add(vat), t.vatAmountTaxCurrency()));
    }

    @Test
    void sectorMustBeWrittenExactlyAsAnafWantsIt() {
        Invoice inv = TestData.expected("case-03");
        Party s = inv.seller();
        Address a = s.address();
        Party spaced = new Party(s.name(), s.vatId(), s.companyId(),
                new Address(a.street(), "Sector 3", a.subdivision(), a.postalCode(), a.countryCode()));
        assertThat(ids(inv.withSeller(spaced))).containsExactly("BR-RO-100");
    }

    @Test
    void paymentTermsOrAnInvoicingPeriodReplaceTheDates() {
        Invoice inv = TestData.expected("case-01").withDueDate(null);
        String terms = writer.write(inv).replaceFirst("<cac:TaxTotal>",
                "<cac:PaymentTerms><cbc:Note>30 zile</cbc:Note></cac:PaymentTerms><cac:TaxTotal>");
        assertThat(validator.validateXml(terms).violations()).isEmpty();

        Invoice eu = TestData.expected("case-04");
        String period = writer.write(eu.withDelivery(new Invoice.Delivery(null, eu.delivery().countryCode())))
                .replaceFirst("<cac:AccountingSupplierParty>", "<cac:InvoicePeriod><cbc:StartDate>2026-09-01</cbc:StartDate>"
                        + "</cac:InvoicePeriod><cac:AccountingSupplierParty>");
        assertThat(validator.validateXml(period).violations()).isEmpty();
    }

    @Test
    void aTaxRegistrationIdIsNotReadAsAVatId() {
        Invoice inv = TestData.expected("case-06"); // seller not VAT registered
        String xml = writer.write(inv).replaceFirst("<cac:PartyLegalEntity>", "<cac:PartyTaxScheme><cbc:CompanyID>"
                + inv.seller().companyId() + "</cbc:CompanyID><cac:TaxScheme/></cac:PartyTaxScheme><cac:PartyLegalEntity>");
        assertThat(validator.validateXml(xml).violations()).isEmpty();
    }

    @Test
    void exponentNotationIsNotAnXmlDecimal() {
        String xml = writer.write(TestData.expected("case-01"));
        String bad = xml.replaceFirst("(<cbc:PayableAmount currencyID=\"RON\">[\\d.]+)", "$1E0");
        assertThat(validator.validateXml(bad).violations()).extracting(Violation::ruleId).contains("XML-02");
    }

    // ---- helpers ----

    private void assertBreaks(UnaryOperator<Invoice> mutation, String... ruleIds) {
        Invoice inv = mutation.apply(TestData.expected("case-01"));
        assertThat(ids(inv)).contains(ruleIds);
    }

    private List<String> ids(Invoice inv) {
        return validator.validateXml(writer.write(inv)).violations().stream().map(Violation::ruleId).toList();
    }
}
