package ro.einvoice.baseline;

import ro.einvoice.agent.DocumentInput;
import ro.einvoice.agent.ExtractionResult;
import ro.einvoice.agent.InvoiceExtractor;
import ro.einvoice.agent.TokenUsage;
import ro.einvoice.model.Address;
import ro.einvoice.model.Invoice;
import ro.einvoice.model.InvoiceLine;
import ro.einvoice.model.InvoiceMath;
import ro.einvoice.model.Party;
import ro.einvoice.model.Totals;
import ro.einvoice.model.VatCategory;
import ro.einvoice.model.VatSubtotal;
import ro.einvoice.registry.CompanyInfo;
import ro.einvoice.registry.CompanyRegistry;
import ro.einvoice.registry.LookupResult;
import ro.einvoice.ubl.UblWriter;
import ro.einvoice.validation.CiusRoValidator;
import ro.einvoice.validation.ValidationReport;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A deliberately simple, offline baseline: regular expressions, arithmetic and the company register, no model.
 * <p>
 * It exists for two reasons: CI can run the whole eval pipeline without an API key, and the eval report can
 * show what the LLM agent adds over the obvious non-AI approach on the same golden set. It finds invoice
 * lines by looking for three numbers where quantity x price = amount, reads VAT markers on the line, takes
 * parties from the first two tax ids it sees and computes the totals itself.
 */
public final class HeuristicExtractor implements InvoiceExtractor {

    private static final Pattern NUMBER = Pattern.compile("(?<![\\w/])\\d{1,3}(?:[.,]\\d{3})*(?:[.,]\\d{1,4})?(?![\\w/])|(?<![\\w/])\\d+(?:[.,]\\d+)?(?![\\w/])");
    private static final Pattern TAX_ID = Pattern.compile("\\b(RO\\s?\\d[\\d ]{1,13}\\d|[A-Z]{2}\\d{8,12}|\\d{6,10})\\b");
    private static final Pattern RO_DATE = Pattern.compile("\\b(\\d{2})\\.(\\d{2})\\.(\\d{4})\\b");
    private static final Pattern ISO_DATE = Pattern.compile("\\b(\\d{4})-(\\d{2})-(\\d{2})\\b");
    private static final Pattern EN_DATE = Pattern.compile("\\b(\\d{1,2}) (January|February|March|April|May|June|July|August|September|October|November|December) (\\d{4})\\b");
    private static final Pattern RO_LONG_DATE = Pattern.compile("\\b(\\d{1,2}) (ianuarie|februarie|martie|aprilie|mai|iunie|iulie|august|septembrie|octombrie|noiembrie|decembrie) (\\d{4})\\b");
    private static final Pattern INVOICE_NO = Pattern.compile("(?i)(?:seria și nr\\.?:|invoice no\\.|invoice|factura nr\\.|factura / invoice\\s+nr\\.|factura fiscala|factura)\\s*:?\\s*([A-Z]{2,4}(?:[ /-][A-Z0-9]+)*[ /-]?\\d{3,})");
    private static final List<String> RO_MONTHS = List.of("ianuarie", "februarie", "martie", "aprilie", "mai", "iunie",
            "iulie", "august", "septembrie", "octombrie", "noiembrie", "decembrie");
    private static final Map<String, String> UNITS = Map.ofEntries(Map.entry("buc", "H87"), Map.entry("pcs", "H87"),
            Map.entry("kg", "KGM"), Map.entry("ore", "HUR"), Map.entry("h", "HUR"), Map.entry("m", "MTR"),
            Map.entry("m3", "MTQ"), Map.entry("t", "TNE"), Map.entry("lună", "MON"), Map.entry("month", "MON"),
            Map.entry("zile", "DAY"), Map.entry("serv", "C62"), Map.entry("cursă", "C62"), Map.entry("trip", "C62"));

    private final CompanyRegistry registry;

    public HeuristicExtractor(CompanyRegistry registry) {
        this.registry = registry;
    }

    @Override
    public String name() {
        return "heuristic-baseline (no LLM)";
    }

    @Override
    public ExtractionResult extract(DocumentInput doc) {
        long t0 = System.nanoTime();
        String text = doc.text() == null ? "" : doc.text();
        List<String> trace = new ArrayList<>();
        List<Party> parties = parties(text, trace);
        Party seller = parties.isEmpty() ? null : parties.get(0);
        Party buyer = parties.size() < 2 ? null : parties.get(1);
        boolean nonVatSeller = seller != null && seller.vatId() == null && seller.isRomanian();
        boolean eur = Pattern.compile("\\b(EUR)\\b").matcher(text).find() && !text.contains("Moneda: RON");

        List<InvoiceLine> lines = lines(text, nonVatSeller);
        trace.add("lines found by quantity x price = amount: " + lines.size());
        List<VatSubtotal> breakdown = InvoiceMath.breakdown(lines, Map.of(
                VatCategory.AE, new InvoiceMath.Exemption("VATEX-EU-AE", "Taxare inversă"),
                VatCategory.K, new InvoiceMath.Exemption("VATEX-EU-IC", "Livrare intracomunitară"),
                VatCategory.O, new InvoiceMath.Exemption("VATEX-EU-O", "Neplătitor de TVA")));
        BigDecimal fx = eur ? fxRate(text) : null;
        Totals totals = InvoiceMath.totals(lines, breakdown, fx);
        List<LocalDate> dates = dates(text);
        LocalDate issue = dates.isEmpty() ? null : dates.get(0);
        LocalDate due = dates.size() < 2 ? null : dates.get(1);
        boolean intraEu = lines.stream().anyMatch(l -> l.vatCategory() == VatCategory.K);

        Invoice inv = new Invoice(number(text), issue, due, "380", eur ? "EUR" : "RON", eur ? "RON" : null,
                seller, buyer, lines, breakdown, totals, null,
                intraEu && buyer != null && buyer.address() != null ? new Invoice.Delivery(issue, buyer.address().countryCode()) : null);
        String xml = new UblWriter().write(inv);
        ValidationReport report = new CiusRoValidator().validateXml(xml);
        trace.add(report.valid() ? "valid" : report.fatal().size() + " validation error(s)");
        return new ExtractionResult(report.valid() ? ExtractionResult.Status.VALID : ExtractionResult.Status.INVALID,
                inv, xml, report, 1, 0, TokenUsage.ZERO, 0, (System.nanoTime() - t0) / 1_000_000, trace, null);
    }

    private List<Party> parties(String text, List<String> trace) {
        List<Party> out = new ArrayList<>();
        Matcher m = TAX_ID.matcher(text);
        while (m.find() && out.size() < 2) {
            String raw = m.group(1).replace(" ", "");
            if (raw.matches("[A-Z]{2}\\d+") && !raw.startsWith("RO")) {
                out.add(new Party(nameBefore(text, m.start()), raw, null, foreignAddress(text, m.end(), raw.substring(0, 2))));
                continue;
            }
            LookupResult r = registry.lookup(raw);
            if (r instanceof LookupResult.Found f) {
                CompanyInfo c = f.company();
                if (out.stream().noneMatch(p -> p.name().equals(c.name()))) {
                    out.add(new Party(c.name(), c.vatId(), c.vatRegistered() ? c.registrationNumber() : c.cui(), c.address()));
                }
            } else {
                trace.add("no register match for " + raw);
            }
        }
        return out;
    }

    private static String nameBefore(String text, int pos) {
        int lineStart = text.lastIndexOf('\n', pos - 1);
        String before = text.substring(Math.max(0, text.lastIndexOf('\n', Math.max(0, lineStart - 1)) + 1), Math.max(0, lineStart));
        return before.replaceAll("^[^:]*:\\s*", "").strip();
    }

    private static Address foreignAddress(String text, int pos, String country) {
        int end = text.indexOf('\n', Math.min(text.length(), text.indexOf('\n', pos) + 1));
        String next = end < 0 ? "" : text.substring(text.indexOf('\n', pos) + 1, end).replaceAll("^[^:]*:\\s*", "");
        String[] parts = next.split(",\\s*");
        return new Address(parts.length > 0 ? parts[0].strip() : null, null, null, null, country);
    }

    private static List<InvoiceLine> lines(String text, boolean nonVatSeller) {
        List<InvoiceLine> out = new ArrayList<>();
        String[] rows = text.split("\n");
        for (int i = 0; i < rows.length; i++) {
            String row = rows[i];
            List<BigDecimal> nums = new ArrayList<>();
            List<Integer> starts = new ArrayList<>();
            Matcher m = NUMBER.matcher(row);
            while (m.find()) {
                BigDecimal v = parse(m.group());
                if (v != null) {
                    nums.add(v);
                    starts.add(m.start());
                }
            }
            InvoiceLine line = triple(row, rows, i, nums, starts, nonVatSeller);
            if (line != null) {
                out.add(line);
            }
        }
        return out;
    }

    private static InvoiceLine triple(String row, String[] rows, int i, List<BigDecimal> nums, List<Integer> starts,
                                      boolean nonVatSeller) {
        for (int a = 0; a < nums.size(); a++) {
            for (int b = a + 1; b < nums.size(); b++) {
                for (int c = b + 1; c < nums.size(); c++) {
                    BigDecimal q = nums.get(a), p = nums.get(b), amount = nums.get(c);
                    if (amount.signum() > 0 && q.multiply(p).subtract(amount).abs().compareTo(new BigDecimal("0.01")) <= 0
                            && q.signum() > 0 && p.signum() > 0) {
                        String desc = row.substring(0, starts.get(a)).replaceAll("^[\\s|#\\-\\d.]*", "")
                                .replaceAll("[|:]", " ").replaceAll("\\s+", " ").strip();
                        if (desc.length() < 3 && i > 0) {
                            desc = rows[i - 1].replaceAll("^\\s*\\d+\\.\\s*", "").strip();
                        }
                        String unit = unit(row.substring(starts.get(a)));
                        desc = desc.replaceAll("\\s+(kg|buc|m|m3|t|ore|h|lună|zile|serv|cursă|trip|pcs|month)$", "");
                        VatCategory cat;
                        BigDecimal rate;
                        Matcher r = Pattern.compile("(\\d{1,2})%").matcher(row.substring(starts.get(c)));
                        if (nonVatSeller) {
                            cat = VatCategory.O;
                            rate = null;
                        } else if (row.contains(" TI") || row.toLowerCase(Locale.ROOT).contains("taxare inversă")) {
                            cat = VatCategory.AE;
                            rate = BigDecimal.ZERO;
                        } else if (row.contains("scutit") || row.contains("0%")) {
                            cat = VatCategory.K;
                            rate = BigDecimal.ZERO;
                        } else if (r.find()) {
                            cat = VatCategory.S;
                            rate = new BigDecimal(r.group(1));
                        } else {
                            cat = VatCategory.S;
                            rate = new BigDecimal("21");
                        }
                        return new InvoiceLine(desc, q, unit, p, InvoiceMath.money(amount), cat, rate);
                    }
                }
            }
        }
        return null;
    }

    private static String unit(String afterQty) {
        Matcher m = Pattern.compile("^[\\d.,]+\\s*\\|?\\s*([\\p{L}0-9]+)").matcher(afterQty);
        if (m.find()) {
            String u = UNITS.get(m.group(1).toLowerCase(Locale.ROOT));
            if (u != null) {
                return u;
            }
        }
        return "H87";
    }

    /** Romanian "1.234,56" and English "1,234.56"; a separator followed by exactly three digits is a thousands separator. */
    static BigDecimal parse(String s) {
        String t = s;
        int lastDot = t.lastIndexOf('.'), lastComma = t.lastIndexOf(',');
        if (lastDot >= 0 && lastComma >= 0) {
            char dec = lastDot > lastComma ? '.' : ',';
            char thou = dec == '.' ? ',' : '.';
            t = t.replace(String.valueOf(thou), "").replace(dec, '.');
        } else if (lastComma >= 0 || lastDot >= 0) {
            char sep = lastComma >= 0 ? ',' : '.';
            int idx = Math.max(lastComma, lastDot);
            boolean thousands = t.length() - idx - 1 == 3 && t.indexOf(sep) == idx && idx <= 3;
            t = thousands ? t.replace(String.valueOf(sep), "") : t.replace(sep, '.');
        }
        try {
            return new BigDecimal(t);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static List<LocalDate> dates(String text) {
        record Hit(int pos, LocalDate date) {
        }
        List<Hit> hits = new ArrayList<>();
        Matcher m = RO_DATE.matcher(text);
        while (m.find()) hits.add(new Hit(m.start(), safe(m.group(3), m.group(2), m.group(1))));
        m = ISO_DATE.matcher(text);
        while (m.find()) hits.add(new Hit(m.start(), safe(m.group(1), m.group(2), m.group(3))));
        m = EN_DATE.matcher(text);
        while (m.find()) hits.add(new Hit(m.start(), LocalDate.parse(m.group(), DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH))));
        m = RO_LONG_DATE.matcher(text);
        while (m.find()) hits.add(new Hit(m.start(), LocalDate.of(Integer.parseInt(m.group(3)), RO_MONTHS.indexOf(m.group(2)) + 1, Integer.parseInt(m.group(1)))));
        return hits.stream().filter(h -> h.date() != null).sorted(java.util.Comparator.comparingInt(Hit::pos)).map(Hit::date).toList();
    }

    private static LocalDate safe(String y, String mo, String d) {
        try {
            return LocalDate.of(Integer.parseInt(y), Integer.parseInt(mo), Integer.parseInt(d));
        } catch (Exception e) {
            return null;
        }
    }

    private static String number(String text) {
        Matcher m = INVOICE_NO.matcher(text);
        return m.find() ? m.group(1).strip() : null;
    }

    private static BigDecimal fxRate(String text) {
        Matcher m = Pattern.compile("1 EUR = (\\d+[.,]\\d+)").matcher(text);
        return m.find() ? new BigDecimal(m.group(1).replace(',', '.')) : null;
    }
}
