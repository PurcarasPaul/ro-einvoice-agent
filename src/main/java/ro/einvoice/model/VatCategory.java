package ro.einvoice.model;

/**
 * VAT category codes (UNCL5305 subset used by EN 16931 / CIUS-RO).
 */
public enum VatCategory {
    S("Standard rate"),
    Z("Zero rated goods"),
    E("Exempt from VAT"),
    AE("VAT reverse charge"),
    K("Intra-community supply"),
    G("Export outside the EU"),
    O("Outside the scope of VAT");

    private final String label;

    VatCategory(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** Categories whose VAT rate must be 0 (BR-Z-05, BR-E-05, BR-AE-05, BR-K-05, BR-G-05). */
    public boolean requiresZeroRate() {
        return this != S && this != O;
    }

    /** Categories that need an exemption reason in the VAT breakdown (BR-E-10, BR-AE-10, BR-K-10, BR-G-10, BR-O-10). */
    public boolean requiresExemptionReason() {
        return this == E || this == AE || this == K || this == G || this == O;
    }
}
