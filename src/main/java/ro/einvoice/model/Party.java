package ro.einvoice.model;

import com.fasterxml.jackson.annotation.JsonIgnore;

/**
 * Seller (BG-4) or buyer (BG-7).
 *
 * @param name      registration name (BT-27 / BT-44)
 * @param vatId     VAT identifier with country prefix, e.g. {@code RO18547290} (BT-31 / BT-48); null if not VAT registered
 * @param companyId legal registration identifier: the CUI without prefix for a Romanian company that is not
 *                  VAT registered, or the trade register number (BT-30 / BT-47)
 * @param address   postal address
 */
public record Party(String name, String vatId, String companyId, Address address) {

    /** True when the party has a Romanian address. */
    @JsonIgnore
    public boolean isRomanian() {
        return address != null && "RO".equalsIgnoreCase(address.countryCode());
    }
}
