package ro.einvoice.model;

import java.math.BigDecimal;

/**
 * Invoice line (BG-25).
 *
 * @param description item name (BT-153)
 * @param quantity    invoiced quantity (BT-129)
 * @param unitCode    UN/ECE rec 20 unit code (BT-130), e.g. {@code H87} piece, {@code KGM} kilogram, {@code HUR} hour
 * @param unitPrice   item net price (BT-146)
 * @param netAmount   line net amount (BT-131)
 * @param vatCategory invoiced item VAT category (BT-151)
 * @param vatRate     invoiced item VAT rate in percent (BT-152)
 */
public record InvoiceLine(String description, BigDecimal quantity, String unitCode, BigDecimal unitPrice,
                          BigDecimal netAmount, VatCategory vatCategory, BigDecimal vatRate) {
}
