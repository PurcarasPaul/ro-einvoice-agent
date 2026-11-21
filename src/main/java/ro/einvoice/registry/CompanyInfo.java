package ro.einvoice.registry;

import ro.einvoice.model.Address;

import java.time.LocalDate;

/**
 * What the registry knows about a Romanian company.
 *
 * @param cui                the fiscal code, digits only
 * @param name               registered name
 * @param vatRegistered      registered for VAT ("platitor de TVA", art. 316); if true the VAT id is RO + cui
 * @param eFacturaRegistered in the RO e-Factura register
 * @param inactive           declared inactive by ANAF
 * @param registrationNumber trade register number, e.g. J12/3456/2019
 * @param address            registered office, with county as ISO 3166-2:RO and Bucharest sectors as SECTORn
 * @param source             {@code ANAF} or {@code fixture}
 * @param asOf               date the data refers to
 */
public record CompanyInfo(String cui, String name, boolean vatRegistered, boolean eFacturaRegistered,
                          boolean inactive, String registrationNumber, Address address, String source,
                          LocalDate asOf) {

    /** The VAT identifier to put on an invoice: RO + CUI for a VAT payer, otherwise null. */
    public String vatId() {
        return vatRegistered ? "RO" + cui : null;
    }
}
