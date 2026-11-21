package ro.einvoice.model;

import java.time.LocalDate;
import java.util.List;

/**
 * The semantic invoice (a practical subset of EN 16931) that the agent extracts and the UBL writer serialises.
 *
 * @param number       invoice number (BT-1)
 * @param issueDate    issue date (BT-2)
 * @param dueDate      payment due date (BT-9); BR-CO-25 wants it when an amount is due
 * @param typeCode     UNTDID 1001 type code (BT-3), {@code 380} for a commercial invoice
 * @param currency     invoice currency (BT-5)
 * @param taxCurrency  VAT accounting currency (BT-6); CIUS-RO wants {@code RON} when {@code currency} is not RON
 * @param seller       seller (BG-4)
 * @param buyer        buyer (BG-7)
 * @param lines        invoice lines (BG-25)
 * @param vatBreakdown VAT breakdown (BG-23)
 * @param totals       document totals (BG-22)
 * @param note         invoice note (BT-22), may be null
 * @param delivery     delivery information (BG-13), required for intra-community supplies; may be null
 */
public record Invoice(String number, LocalDate issueDate, LocalDate dueDate, String typeCode, String currency,
                      String taxCurrency, Party seller, Party buyer, List<InvoiceLine> lines,
                      List<VatSubtotal> vatBreakdown, Totals totals, String note, Delivery delivery) {

    /**
     * Delivery (BG-13).
     *
     * @param date        actual delivery date (BT-72)
     * @param countryCode deliver-to country code (BT-80)
     */
    public record Delivery(LocalDate date, String countryCode) {
    }

    public Invoice {
        lines = lines == null ? List.of() : List.copyOf(lines);
        vatBreakdown = vatBreakdown == null ? List.of() : List.copyOf(vatBreakdown);
    }

    public Invoice withSeller(Party p) {
        return new Invoice(number, issueDate, dueDate, typeCode, currency, taxCurrency, p, buyer, lines, vatBreakdown, totals, note, delivery);
    }

    public Invoice withBuyer(Party p) {
        return new Invoice(number, issueDate, dueDate, typeCode, currency, taxCurrency, seller, p, lines, vatBreakdown, totals, note, delivery);
    }

    public Invoice withLines(List<InvoiceLine> l) {
        return new Invoice(number, issueDate, dueDate, typeCode, currency, taxCurrency, seller, buyer, l, vatBreakdown, totals, note, delivery);
    }

    public Invoice withVatBreakdown(List<VatSubtotal> b) {
        return new Invoice(number, issueDate, dueDate, typeCode, currency, taxCurrency, seller, buyer, lines, b, totals, note, delivery);
    }

    public Invoice withTotals(Totals t) {
        return new Invoice(number, issueDate, dueDate, typeCode, currency, taxCurrency, seller, buyer, lines, vatBreakdown, t, note, delivery);
    }

    public Invoice withTaxCurrency(String c) {
        return new Invoice(number, issueDate, dueDate, typeCode, currency, c, seller, buyer, lines, vatBreakdown, totals, note, delivery);
    }

    public Invoice withDueDate(LocalDate d) {
        return new Invoice(number, issueDate, d, typeCode, currency, taxCurrency, seller, buyer, lines, vatBreakdown, totals, note, delivery);
    }

    public Invoice withDelivery(Delivery d) {
        return new Invoice(number, issueDate, dueDate, typeCode, currency, taxCurrency, seller, buyer, lines, vatBreakdown, totals, note, d);
    }
}
