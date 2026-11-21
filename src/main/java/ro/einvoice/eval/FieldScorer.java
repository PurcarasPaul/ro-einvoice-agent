package ro.einvoice.eval;

import ro.einvoice.model.Address;
import ro.einvoice.model.Invoice;
import ro.einvoice.model.InvoiceLine;
import ro.einvoice.model.InvoiceMath.VatKey;
import ro.einvoice.model.Party;
import ro.einvoice.model.Totals;
import ro.einvoice.model.VatCategory;
import ro.einvoice.model.VatSubtotal;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Field-level comparison of an extracted invoice with the golden one.
 * <p>
 * Both invoices are flattened to {@code path -> value} (e.g. {@code lines[2].netAmount}). A field counts as
 * <em>expected</em> when the golden value is not null, as <em>predicted</em> when the extracted value is not
 * null, and as <em>correct</em> when both match after normalisation. Precision = correct / predicted (a
 * hallucinated value hurts it), recall = correct / expected (a missed value hurts it).
 * <p>
 * Normalisation: amounts compare as numbers; text is NFC, case- and space-insensitive, with the Romanian
 * cedilla letters (ş ţ) treated as the comma-below letters (ș ț); company names also ignore dots and commas
 * ("S.R.L." = "SRL"); street and item names accept a small edit distance (OCR-level differences).
 */
public final class FieldScorer {

    public enum Group { HEADER, PARTIES, LINES, VAT, TOTALS }

    public record Mismatch(String field, String expected, String actual) {
    }

    public record GroupScore(int expected, int predicted, int correct) {
        public GroupScore plus(GroupScore o) {
            return new GroupScore(expected + o.expected, predicted + o.predicted, correct + o.correct);
        }

        public double precision() {
            return predicted == 0 ? 0 : (double) correct / predicted;
        }

        public double recall() {
            return expected == 0 ? 0 : (double) correct / expected;
        }

        public double f1() {
            double p = precision(), r = recall();
            return p + r == 0 ? 0 : 2 * p * r / (p + r);
        }
    }

    public record Score(Map<Group, GroupScore> groups, List<Mismatch> mismatches) {
        public GroupScore total() {
            return groups.values().stream().reduce(new GroupScore(0, 0, 0), GroupScore::plus);
        }
    }

    enum Kind { EXACT, NUMBER, NAME, FUZZY }

    private record Field(Group group, String path, Object value, Kind kind) {
    }

    public Score score(Invoice expected, Invoice actual) {
        Map<String, Field> exp = flatten(expected);
        Map<String, Field> act = actual == null ? Map.of() : flatten(actual);
        Map<Group, int[]> counts = new LinkedHashMap<>();
        for (Group g : Group.values()) {
            counts.put(g, new int[3]);
        }
        List<Mismatch> mismatches = new ArrayList<>();
        var paths = new java.util.LinkedHashSet<String>();
        paths.addAll(exp.keySet());
        paths.addAll(act.keySet());
        for (String path : paths) {
            Field e = exp.get(path);
            Field a = act.get(path);
            Object ev = e == null ? null : e.value();
            Object av = a == null ? null : a.value();
            if (ev == null && av == null) {
                continue;
            }
            Field ref = e != null ? e : a;
            int[] c = counts.get(ref.group());
            if (ev != null) c[0]++;
            if (av != null) c[1]++;
            if (ev != null && av != null && same(ev, av, ref.kind())) {
                c[2]++;
            } else {
                mismatches.add(new Mismatch(path, str(ev), str(av)));
            }
        }
        Map<Group, GroupScore> groups = new LinkedHashMap<>();
        counts.forEach((g, c) -> groups.put(g, new GroupScore(c[0], c[1], c[2])));
        return new Score(groups, mismatches);
    }

    // ---- flattening ----

    private static Map<String, Field> flatten(Invoice inv) {
        Map<String, Field> m = new LinkedHashMap<>();
        put(m, Group.HEADER, "number", inv.number(), Kind.EXACT);
        put(m, Group.HEADER, "issueDate", inv.issueDate(), Kind.EXACT);
        put(m, Group.HEADER, "dueDate", inv.dueDate(), Kind.EXACT);
        put(m, Group.HEADER, "typeCode", inv.typeCode(), Kind.EXACT);
        put(m, Group.HEADER, "currency", inv.currency(), Kind.EXACT);
        put(m, Group.HEADER, "taxCurrency", inv.taxCurrency(), Kind.EXACT);
        if (inv.delivery() != null) {
            put(m, Group.HEADER, "delivery.date", inv.delivery().date(), Kind.EXACT);
            put(m, Group.HEADER, "delivery.countryCode", inv.delivery().countryCode(), Kind.EXACT);
        }
        party(m, "seller", inv.seller());
        party(m, "buyer", inv.buyer());
        for (int i = 0; i < inv.lines().size(); i++) {
            InvoiceLine l = inv.lines().get(i);
            String p = "lines[" + (i + 1) + "].";
            put(m, Group.LINES, p + "description", l.description(), Kind.FUZZY);
            put(m, Group.LINES, p + "quantity", l.quantity(), Kind.NUMBER);
            put(m, Group.LINES, p + "unitCode", l.unitCode(), Kind.EXACT);
            put(m, Group.LINES, p + "unitPrice", l.unitPrice(), Kind.NUMBER);
            put(m, Group.LINES, p + "netAmount", l.netAmount(), Kind.NUMBER);
            put(m, Group.LINES, p + "vatCategory", l.vatCategory(), Kind.EXACT);
            put(m, Group.LINES, p + "vatRate", rate(l.vatCategory(), l.vatRate()), Kind.NUMBER);
        }
        for (VatSubtotal st : inv.vatBreakdown()) {
            if (st.category() == null) {
                continue;
            }
            VatKey key = VatKey.of(st.category(), st.category() == VatCategory.O ? null : st.rate());
            String p = "vat[" + key.category() + " " + key.rate().toPlainString() + "].";
            put(m, Group.VAT, p + "taxableAmount", st.taxableAmount(), Kind.NUMBER);
            put(m, Group.VAT, p + "taxAmount", st.taxAmount(), Kind.NUMBER);
            put(m, Group.VAT, p + "exemptionReasonCode", st.exemptionReasonCode(), Kind.EXACT);
        }
        Totals t = inv.totals();
        if (t != null) {
            put(m, Group.TOTALS, "totals.lineExtension", t.lineExtension(), Kind.NUMBER);
            put(m, Group.TOTALS, "totals.taxExclusive", t.taxExclusive(), Kind.NUMBER);
            put(m, Group.TOTALS, "totals.vatAmount", t.vatAmount(), Kind.NUMBER);
            put(m, Group.TOTALS, "totals.taxInclusive", t.taxInclusive(), Kind.NUMBER);
            put(m, Group.TOTALS, "totals.payable", t.payable(), Kind.NUMBER);
            put(m, Group.TOTALS, "totals.vatAmountTaxCurrency", t.vatAmountTaxCurrency(), Kind.NUMBER);
        }
        return m;
    }

    private static BigDecimal rate(VatCategory cat, BigDecimal rate) {
        return cat == VatCategory.O ? null : rate;
    }

    private static void party(Map<String, Field> m, String who, Party p) {
        if (p == null) {
            return;
        }
        put(m, Group.PARTIES, who + ".name", p.name(), Kind.NAME);
        put(m, Group.PARTIES, who + ".vatId", p.vatId(), Kind.EXACT);
        put(m, Group.PARTIES, who + ".companyId", p.companyId(), Kind.EXACT);
        Address a = p.address();
        if (a != null) {
            put(m, Group.PARTIES, who + ".address.street", a.street(), Kind.FUZZY);
            put(m, Group.PARTIES, who + ".address.city", a.city(), Kind.NAME);
            put(m, Group.PARTIES, who + ".address.subdivision", a.subdivision(), Kind.EXACT);
            put(m, Group.PARTIES, who + ".address.postalCode", a.postalCode(), Kind.EXACT);
            put(m, Group.PARTIES, who + ".address.countryCode", a.countryCode(), Kind.EXACT);
        }
    }

    private static void put(Map<String, Field> m, Group g, String path, Object value, Kind kind) {
        Object v = value instanceof String s && s.isBlank() ? null : value;
        m.put(path, new Field(g, path, v, kind));
    }

    // ---- comparison ----

    static boolean same(Object e, Object a, Kind kind) {
        return switch (kind) {
            case NUMBER -> e instanceof BigDecimal be && a instanceof BigDecimal ba && be.compareTo(ba) == 0;
            case EXACT -> norm(e.toString()).replace(" ", "").equals(norm(a.toString()).replace(" ", ""));
            case NAME -> norm(e.toString()).replaceAll("[.,]", "").replace(" ", "")
                    .equals(norm(a.toString()).replaceAll("[.,]", "").replace(" ", ""));
            case FUZZY -> similarity(norm(e.toString()), norm(a.toString())) >= 0.9;
        };
    }

    static String norm(String s) {
        String n = Normalizer.normalize(s, Normalizer.Form.NFC)
                .replace('ş', 'ș').replace('ţ', 'ț').replace('Ş', 'Ș').replace('Ţ', 'Ț');
        return n.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
    }

    static double similarity(String a, String b) {
        if (a.equals(b)) {
            return 1;
        }
        int max = Math.max(a.length(), b.length());
        return max == 0 ? 1 : 1.0 - (double) levenshtein(a, b) / max;
    }

    private static int levenshtein(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }

    private static String str(Object o) {
        return o == null ? null : o instanceof BigDecimal b ? b.toPlainString() : Objects.toString(o);
    }
}
