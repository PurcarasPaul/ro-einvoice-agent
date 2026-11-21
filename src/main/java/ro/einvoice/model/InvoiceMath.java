package ro.einvoice.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Money arithmetic shared by the validator, the golden-set generator and the baseline extractor.
 */
public final class InvoiceMath {

    private InvoiceMath() {
    }

    public static BigDecimal money(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal vatOf(BigDecimal taxable, BigDecimal ratePercent) {
        return money(taxable.multiply(ratePercent).divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP));
    }

    /** Groups lines into one VAT breakdown row: category plus rate. */
    public record VatKey(VatCategory category, BigDecimal rate) {
        public static VatKey of(VatCategory category, BigDecimal rate) {
            BigDecimal r = rate == null ? BigDecimal.ZERO : rate.stripTrailingZeros();
            return new VatKey(category, r.scale() < 0 ? r.setScale(0) : r);
        }
    }

    /** Exemption reason for a VAT breakdown row. */
    public record Exemption(String code, String text) {
    }

    /** Sum of line net amounts per (category, rate), in line order. */
    public static Map<VatKey, BigDecimal> taxableByKey(List<InvoiceLine> lines) {
        Map<VatKey, BigDecimal> out = new LinkedHashMap<>();
        for (InvoiceLine line : lines) {
            if (line.vatCategory() == null || line.netAmount() == null) {
                continue;
            }
            out.merge(VatKey.of(line.vatCategory(), line.vatRate()), line.netAmount(), BigDecimal::add);
        }
        return out;
    }

    /** Builds the VAT breakdown from the lines; exemption reasons are looked up by category. */
    public static List<VatSubtotal> breakdown(List<InvoiceLine> lines, Map<VatCategory, Exemption> exemptions) {
        List<VatSubtotal> rows = new ArrayList<>();
        taxableByKey(lines).forEach((key, taxable) -> {
            Exemption ex = exemptions.get(key.category());
            rows.add(new VatSubtotal(key.category(), key.rate(), money(taxable), vatOf(taxable, key.rate()),
                    ex == null ? null : ex.code(), ex == null ? null : ex.text()));
        });
        return rows;
    }

    /** Totals with no document-level allowances, charges or prepayments. */
    public static Totals totals(List<InvoiceLine> lines, List<VatSubtotal> breakdown, BigDecimal fxToRon) {
        BigDecimal net = money(lines.stream().map(InvoiceLine::netAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
        BigDecimal vat = money(breakdown.stream().map(VatSubtotal::taxAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
        BigDecimal gross = net.add(vat);
        BigDecimal vatRon = fxToRon == null ? null : money(vat.multiply(fxToRon));
        return new Totals(net, net, vat, gross, gross, vatRon);
    }
}
