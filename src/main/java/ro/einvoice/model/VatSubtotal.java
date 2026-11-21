package ro.einvoice.model;

import java.math.BigDecimal;

/**
 * One row of the VAT breakdown (BG-23).
 *
 * @param category            VAT category (BT-118)
 * @param rate                VAT rate in percent (BT-119)
 * @param taxableAmount       taxable amount (BT-116)
 * @param taxAmount           VAT amount (BT-117)
 * @param exemptionReasonCode VATEX code (BT-121), e.g. {@code VATEX-EU-AE}
 * @param exemptionReason     exemption reason text (BT-120)
 */
public record VatSubtotal(VatCategory category, BigDecimal rate, BigDecimal taxableAmount, BigDecimal taxAmount,
                          String exemptionReasonCode, String exemptionReason) {
}
