package ro.einvoice.model;

import java.math.BigDecimal;

/**
 * Document totals as stated on the invoice (BG-22).
 *
 * @param lineExtension         sum of line net amounts (BT-106)
 * @param taxExclusive          total without VAT (BT-109)
 * @param vatAmount             total VAT in the invoice currency (BT-110)
 * @param taxInclusive          total with VAT (BT-112)
 * @param payable               amount due (BT-115)
 * @param vatAmountTaxCurrency  total VAT in the tax currency (BT-111), required by CIUS-RO when the invoice is not in RON
 */
public record Totals(BigDecimal lineExtension, BigDecimal taxExclusive, BigDecimal vatAmount, BigDecimal taxInclusive,
                     BigDecimal payable, BigDecimal vatAmountTaxCurrency) {
}
