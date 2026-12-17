package ro.einvoice.ubl;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import ro.einvoice.model.Address;
import ro.einvoice.model.Invoice;
import ro.einvoice.model.InvoiceLine;
import ro.einvoice.model.Party;
import ro.einvoice.model.VatCategory;
import ro.einvoice.model.VatSubtotal;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.math.RoundingMode;

import static ro.einvoice.ubl.Ubl.NS_CAC;
import static ro.einvoice.ubl.Ubl.NS_CBC;
import static ro.einvoice.ubl.Ubl.NS_INVOICE;

/**
 * Serialises an {@link Invoice} as a UBL 2.1 Invoice with the CIUS-RO customization ID.
 * Element order follows the UBL 2.1 XSD.
 */
public final class UblWriter {

    public String write(Invoice inv) {
        try {
            var dbf = DocumentBuilderFactory.newInstance();
            dbf.setNamespaceAware(true);
            Document doc = dbf.newDocumentBuilder().newDocument();
            Element root = doc.createElementNS(NS_INVOICE, "Invoice");
            root.setAttributeNS("http://www.w3.org/2000/xmlns/", "xmlns:cac", NS_CAC);
            root.setAttributeNS("http://www.w3.org/2000/xmlns/", "xmlns:cbc", NS_CBC);
            doc.appendChild(root);
            var w = new W(doc);

            w.cbc(root, "CustomizationID", Ubl.CIUS_RO_CUSTOMIZATION);
            w.cbc(root, "ID", inv.number());
            w.cbc(root, "IssueDate", inv.issueDate() == null ? null : inv.issueDate().toString());
            w.cbc(root, "DueDate", inv.dueDate() == null ? null : inv.dueDate().toString());
            w.cbc(root, "InvoiceTypeCode", inv.typeCode());
            w.cbc(root, "Note", inv.note());
            w.cbc(root, "DocumentCurrencyCode", inv.currency());
            w.cbc(root, "TaxCurrencyCode", inv.taxCurrency());

            party(w, w.cac(root, "AccountingSupplierParty"), inv.seller());
            party(w, w.cac(root, "AccountingCustomerParty"), inv.buyer());
            if (inv.delivery() != null) {
                Element del = w.cac(root, "Delivery");
                w.cbc(del, "ActualDeliveryDate", inv.delivery().date() == null ? null : inv.delivery().date().toString());
                if (inv.delivery().countryCode() != null) {
                    // CIUS-RO BR-RO-180 / BR-RO-200: a delivery address needs a street and a city. We deliver to
                    // the buyer's address when the country matches, which is what these invoices state.
                    Element addr = w.cac(w.cac(del, "DeliveryLocation"), "Address");
                    Address b = inv.buyer() == null ? null : inv.buyer().address();
                    if (b != null && inv.delivery().countryCode().equals(b.countryCode())) {
                        w.cbc(addr, "StreetName", b.street());
                        w.cbc(addr, "CityName", b.city());
                        w.cbc(addr, "PostalZone", b.postalCode());
                        w.cbc(addr, "CountrySubentity", b.subdivision());
                    }
                    w.cbc(w.cac(addr, "Country"), "IdentificationCode", inv.delivery().countryCode());
                }
            }

            String cur = inv.currency();
            var totals = inv.totals();
            Element taxTotal = w.cac(root, "TaxTotal");
            w.amount(taxTotal, "TaxAmount", totals == null ? null : totals.vatAmount(), cur);
            for (VatSubtotal st : inv.vatBreakdown()) {
                Element sub = w.cac(taxTotal, "TaxSubtotal");
                w.amount(sub, "TaxableAmount", st.taxableAmount(), cur);
                w.amount(sub, "TaxAmount", st.taxAmount(), cur);
                Element cat = w.cac(sub, "TaxCategory");
                w.cbc(cat, "ID", st.category() == null ? null : st.category().name());
                if (st.category() != VatCategory.O) { // BR-O-05/BR-O-11: no rate outside the scope of VAT
                    w.cbc(cat, "Percent", plain(st.rate()));
                }
                w.cbc(cat, "TaxExemptionReasonCode", st.exemptionReasonCode());
                w.cbc(cat, "TaxExemptionReason", st.exemptionReason());
                w.cbc(w.cac(cat, "TaxScheme"), "ID", "VAT");
            }
            if (inv.taxCurrency() != null && !inv.taxCurrency().equals(cur) && totals != null) {
                Element ronTotal = w.cac(root, "TaxTotal");
                w.amount(ronTotal, "TaxAmount", totals.vatAmountTaxCurrency(), inv.taxCurrency());
            }

            if (totals != null) {
                Element lmt = w.cac(root, "LegalMonetaryTotal");
                w.amount(lmt, "LineExtensionAmount", totals.lineExtension(), cur);
                w.amount(lmt, "TaxExclusiveAmount", totals.taxExclusive(), cur);
                w.amount(lmt, "TaxInclusiveAmount", totals.taxInclusive(), cur);
                w.amount(lmt, "PayableAmount", totals.payable(), cur);
            }

            int n = 1;
            for (InvoiceLine line : inv.lines()) {
                Element il = w.cac(root, "InvoiceLine");
                w.cbc(il, "ID", Integer.toString(n++));
                Element qty = w.cbc(il, "InvoicedQuantity", plain(line.quantity()));
                if (qty != null && line.unitCode() != null) {
                    qty.setAttribute("unitCode", line.unitCode());
                }
                w.amount(il, "LineExtensionAmount", line.netAmount(), cur);
                Element item = w.cac(il, "Item");
                w.cbc(item, "Name", line.description());
                Element ctc = w.cac(item, "ClassifiedTaxCategory");
                w.cbc(ctc, "ID", line.vatCategory() == null ? null : line.vatCategory().name());
                if (line.vatCategory() != VatCategory.O) {
                    w.cbc(ctc, "Percent", plain(line.vatRate()));
                }
                w.cbc(w.cac(ctc, "TaxScheme"), "ID", "VAT");
                Element price = w.cac(il, "Price");
                w.unitPrice(price, line.unitPrice(), cur);
            }

            var tf = TransformerFactory.newInstance().newTransformer();
            tf.setOutputProperty(OutputKeys.INDENT, "yes");
            tf.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            tf.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
            var out = new StringWriter();
            tf.transform(new DOMSource(doc), new StreamResult(out));
            return out.toString();
        } catch (Exception e) {
            throw new IllegalStateException("Could not write UBL", e);
        }
    }

    private static void party(W w, Element wrapper, Party p) {
        if (p == null) {
            return;
        }
        Element party = w.cac(wrapper, "Party");
        Address a = p.address();
        if (a != null) {
            Element pa = w.cac(party, "PostalAddress");
            w.cbc(pa, "StreetName", a.street());
            w.cbc(pa, "CityName", a.city());
            w.cbc(pa, "PostalZone", a.postalCode());
            w.cbc(pa, "CountrySubentity", a.subdivision());
            w.cbc(w.cac(pa, "Country"), "IdentificationCode", a.countryCode());
        }
        if (p.vatId() != null && !p.vatId().isBlank()) {
            Element pts = w.cac(party, "PartyTaxScheme");
            w.cbc(pts, "CompanyID", p.vatId());
            w.cbc(w.cac(pts, "TaxScheme"), "ID", "VAT");
        }
        Element ple = w.cac(party, "PartyLegalEntity");
        w.cbc(ple, "RegistrationName", p.name());
        w.cbc(ple, "CompanyID", p.companyId());
    }

    static String plain(BigDecimal v) {
        if (v == null) {
            return null;
        }
        BigDecimal s = v.stripTrailingZeros();
        return (s.scale() < 0 ? s.setScale(0) : s).toPlainString();
    }

    private record W(Document doc) {
        Element cac(Element parent, String name) {
            Element e = doc.createElementNS(NS_CAC, "cac:" + name);
            parent.appendChild(e);
            return e;
        }

        Element cbc(Element parent, String name, String text) {
            if (text == null || text.isBlank()) {
                return null;
            }
            Element e = doc.createElementNS(NS_CBC, "cbc:" + name);
            e.setTextContent(text);
            parent.appendChild(e);
            return e;
        }

        void amount(Element parent, String name, BigDecimal value, String currency) {
            if (value != null) {
                money(parent, name, value.setScale(2, RoundingMode.HALF_UP), currency);
            }
        }

        /** BT-146 may have more than 2 decimals; rounding it would break quantity x price = line amount. */
        void unitPrice(Element parent, BigDecimal value, String currency) {
            if (value != null) {
                money(parent, "PriceAmount", value.scale() < 2 ? value.setScale(2) : value, currency);
            }
        }

        private void money(Element parent, String name, BigDecimal value, String currency) {
            Element e = cbc(parent, name, value.toPlainString());
            if (currency != null) {
                e.setAttribute("currencyID", currency);
            }
        }
    }
}
