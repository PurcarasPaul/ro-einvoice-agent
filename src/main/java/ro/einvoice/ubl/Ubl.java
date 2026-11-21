package ro.einvoice.ubl;

/** UBL 2.1 namespaces and the CIUS-RO customization identifier. */
public final class Ubl {

    public static final String NS_INVOICE = "urn:oasis:names:specification:ubl:schema:xsd:Invoice-2";
    public static final String NS_CAC = "urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2";
    public static final String NS_CBC = "urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2";

    /** BT-24 for Romanian e-Factura (CIUS-RO 1.0.1). */
    public static final String CIUS_RO_CUSTOMIZATION =
            "urn:cen.eu:en16931:2017#compliant#urn:efactura.mfinante.ro:CIUS-RO:1.0.1";

    private Ubl() {
    }
}
