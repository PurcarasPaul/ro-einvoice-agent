package ro.einvoice.eval;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import ro.einvoice.model.Address;
import ro.einvoice.model.Invoice;
import ro.einvoice.model.InvoiceLine;
import ro.einvoice.model.InvoiceMath;
import ro.einvoice.model.InvoiceMath.Exemption;
import ro.einvoice.model.Party;
import ro.einvoice.model.Totals;
import ro.einvoice.model.VatCategory;
import ro.einvoice.model.VatSubtotal;
import ro.einvoice.registry.CompanyInfo;
import ro.einvoice.validation.RomanianCui;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Generates the synthetic golden set: fictional companies, invoices rendered in six different layouts
 * (Romanian, English, bilingual, pipe table, e-mail body, two-line receipt), three of them as PDF.
 * <p>
 * Every company is invented. Romanian CUIs are 10-digit numbers with a valid check digit, far above the
 * range ANAF has assigned, and were checked once against ANAF to be absent. Foreign VAT ids use 999 test
 * prefixes. Run: {@code java -jar target/ro-einvoice-agent.jar generate-golden eval/golden}.
 */
public final class GoldenSetGenerator {

    static final BigDecimal EUR_RON = new BigDecimal("5.0874");
    static final LocalDate AS_OF = LocalDate.of(2026, 11, 20);
    private static final Exemption AE = new Exemption("VATEX-EU-AE", "Taxare inversă");
    private static final Exemption K = new Exemption("VATEX-EU-IC", "Livrare intracomunitară scutită conform art. 294 alin. (2) lit. a) Cod fiscal");
    private static final Exemption O = new Exemption("VATEX-EU-O", "Neplătitor de TVA");
    private static final Map<VatCategory, Exemption> EXEMPTIONS = Map.of(VatCategory.AE, AE, VatCategory.K, K, VatCategory.O, O);

    /** A fictional company and how it prints itself. */
    record Co(String key, String cui, String name, String shortName, boolean vat, String regCom, Address address,
              String printedAddress, String vatIdForeign) {

        Party party(boolean shortForm) {
            if (vatIdForeign != null) {
                return new Party(name, vatIdForeign, null, address);
            }
            return new Party(name, vat ? "RO" + cui : null, vat ? regCom : cui, address);
        }

        CompanyInfo info() {
            return new CompanyInfo(cui, name.toUpperCase(Locale.ROOT), vat, true, false, regCom, address, "fixture", AS_OF);
        }

        String printedCui() {
            return vatIdForeign != null ? vatIdForeign : (vat ? "RO" + cui : cui);
        }
    }

    record Item(String description, String unitCode, String printedUnit, String price, VatCategory cat, String rate) {
    }

    record Case(String id, Co seller, Co buyer, String currency, String layout, boolean pdf, List<InvoiceLine> lines,
                Invoice invoice, List<String> tags) {
    }

    static String cui(String body) {
        return body + RomanianCui.checkDigit(body);
    }

    static final Co LIVADA = new Co("livada", cui("910000123"), "Livada Verde Agro S.R.L.", "Livada Verde",
            true, "J12/1187/2016", new Address("Str. Fabricii nr. 12", "Cluj-Napoca", "RO-CJ", "400620", "RO"),
            "Str. Fabricii nr. 12, Cluj-Napoca, jud. Cluj, 400620", null);
    static final Co CARAMIDA = new Co("caramida", cui("910000248"), "Cărămida Albastră Construct S.R.L.", "Cărămida Albastră",
            true, "J22/905/2011", new Address("Șos. Păcurari nr. 87", "Iași", "RO-IS", "700545", "RO"),
            "Șos. Păcurari nr. 87, Iași, jud. Iași, 700545", null);
    static final Co PIXEL = new Co("pixel", cui("910000371"), "Studio Pixel Nord S.R.L.", "Studio Pixel Nord",
            true, "J40/14522/2019", new Address("Bd. Unirii nr. 45, bl. E3, ap. 12", "SECTOR3", "RO-B", "030823", "RO"),
            "Bd. Unirii nr. 45, bl. E3, ap. 12, Sector 3, București, 030823", null);
    static final Co TESATORIA = new Co("tesatoria", cui("910000495"), "Țesătoria Mureșeană S.A.", "Țesătoria Mureșeană",
            true, "J26/77/1998", new Address("Str. Gheorghe Doja nr. 156", "Târgu Mureș", "RO-MS", "540146", "RO"),
            "Str. Gheorghe Doja nr. 156, Târgu Mureș, jud. Mureș, 540146", null);
    static final Co BRUTARIA = new Co("brutaria", cui("910000519"), "Brutăria Spicul de Aur S.R.L.", "Spicul de Aur",
            true, "J08/2210/2014", new Address("Str. Lungă nr. 203", "Brașov", "RO-BV", "500058", "RO"),
            "Str. Lungă nr. 203, Brașov, jud. Brașov, 500058", null);
    static final Co CONSULT = new Co("consult", cui("910000642"), "Consult Fiscal Delta S.R.L.", "Consult Fiscal Delta",
            false, "J13/3301/2021", new Address("Str. Mircea cel Bătrân nr. 9", "Constanța", "RO-CT", "900663", "RO"),
            "Str. Mircea cel Bătrân nr. 9, Constanța, jud. Constanța, 900663", null);
    static final Co LEMN = new Co("lemn", cui("910000766"), "Atelier Lemn Bucovina S.R.L.", "Atelier Lemn Bucovina",
            true, "J33/640/2013", new Address("Calea Unirii nr. 31", "Suceava", "RO-SV", "720015", "RO"),
            "Calea Unirii nr. 31, Suceava, jud. Suceava, 720015", null);
    static final Co DUNAREA = new Co("dunarea", cui("910000883"), "Logistic Dunărea Trans S.R.L.", "Dunărea Trans",
            true, "J17/1456/2010", new Address("Str. Portului nr. 64", "Galați", "RO-GL", "800025", "RO"),
            "Str. Portului nr. 64, Galați, jud. Galați, 800025", null);
    static final Co LABUTA = new Co("labuta", cui("910000907"), "Clinica Veterinară Lăbuța S.R.L.", "Clinica Lăbuța",
            false, "J35/5120/2022", new Address("Str. Ștefan cel Mare nr. 4", "Timișoara", "RO-TM", "300171", "RO"),
            "Str. Ștefan cel Mare nr. 4, Timișoara, jud. Timiș, 300171", null);
    static final Co ARCADIA = new Co("arcadia", cui("910001024"), "Soft Arcadia Labs S.R.L.", "Arcadia Labs",
            true, "J40/8890/2020", new Address("Str. Buzești nr. 71, et. 4", "SECTOR1", "RO-B", "011013", "RO"),
            "Str. Buzești nr. 71, et. 4, Sector 1, București, 011013", null);
    static final Co FERMA = new Co("ferma", cui("910001148"), "Ferma Câmpia Bărăganului S.R.L.", "Ferma Bărăgan",
            true, "J21/312/2008", new Address("DN2A km 18", "Slobozia", "RO-IL", "920001", "RO"),
            "DN2A km 18, Slobozia, jud. Ialomița, 920001", null);
    static final Co SOLAR = new Co("solar", cui("910001261"), "Energo Solar Vest S.R.L.", "Energo Solar",
            true, "J05/2788/2018", new Address("Str. Republicii nr. 28", "Oradea", "RO-BH", "410167", "RO"),
            "Str. Republicii nr. 28, Oradea, jud. Bihor, 410167", null);
    static final Co NORDLICHT = new Co("nordlicht", null, "Nordlicht Maschinenbau GmbH", "Nordlicht", true, null,
            new Address("Industriestraße 14", "Stuttgart", "DE-BW", "70565", "DE"),
            "Industriestraße 14, 70565 Stuttgart, Baden-Württemberg, Germany", "DE999000111");
    static final Co LUMIERE = new Co("lumiere", null, "Atelier Lumière SARL", "Atelier Lumière", true, null,
            new Address("12 rue de la Charité", "Lyon", "FR-69", "69002", "FR"),
            "12 rue de la Charité, 69002 Lyon, Rhône, France", "FR99999000111");
    static final Co DUNA = new Co("duna", null, "Duna Logisztika Kft.", "Duna Logisztika", true, null,
            new Address("Ipar utca 3", "Győr", "HU-GS", "9027", "HU"),
            "Ipar utca 3, 9027 Győr, Győr-Moson-Sopron, Hungary", "HU99900011");

    static final List<Co> COMPANIES = List.of(LIVADA, CARAMIDA, PIXEL, TESATORIA, BRUTARIA, CONSULT, LEMN, DUNAREA,
            LABUTA, ARCADIA, FERMA, SOLAR, NORDLICHT, LUMIERE, DUNA);

    static final Map<String, List<Item>> CATALOG = Map.ofEntries(
            Map.entry("livada", List.of(
                    item("Mere Ionatan, calibru 65+", "KGM", "kg", "3.60", VatCategory.S, "11"),
                    item("Pere Williams", "KGM", "kg", "5.40", VatCategory.S, "11"),
                    item("Prune uscate ambalate 500 g", "H87", "buc", "12.50", VatCategory.S, "11"),
                    item("Suc de mere natural 3 l", "H87", "buc", "24.90", VatCategory.S, "11"),
                    item("Lăzi plastic returnabile", "H87", "buc", "18.00", VatCategory.S, "21"))),
            Map.entry("caramida", List.of(
                    item("Cărămidă Porotherm 25 N+F", "H87", "buc", "7.85", VatCategory.S, "21"),
                    item("Ciment Portland 40 kg", "H87", "buc", "32.50", VatCategory.S, "21"),
                    item("Mortar adeziv 25 kg", "H87", "buc", "41.20", VatCategory.S, "21"),
                    item("Plasă sudată 2x3 m", "H87", "buc", "89.00", VatCategory.S, "21"),
                    item("Transport materiale pe șantier", "C62", "serv", "350.00", VatCategory.S, "21"))),
            Map.entry("pixel", List.of(
                    item("Design identitate vizuală", "C62", "serv", "4500.00", VatCategory.S, "21"),
                    item("Ore design UI/UX", "HUR", "ore", "180.00", VatCategory.S, "21"),
                    item("Ilustrații pentru campanie", "H87", "buc", "650.00", VatCategory.S, "21"),
                    item("Abonament mentenanță site", "MON", "lună", "900.00", VatCategory.S, "21"))),
            Map.entry("tesatoria", List.of(
                    item("Țesătură in 100%, lățime 150 cm", "MTR", "m", "38.40", VatCategory.S, "21"),
                    item("Pânză bumbac organic", "MTR", "m", "24.75", VatCategory.S, "21"),
                    item("Material tapițerie catifea", "MTR", "m", "52.10", VatCategory.S, "21"))),
            Map.entry("tesatoria-eu", List.of(
                    item("Linen fabric 100%, 150 cm / Țesătură in", "MTR", "m", "7.60", VatCategory.K, "0"),
                    item("Organic cotton canvas / Pânză bumbac", "MTR", "m", "4.95", VatCategory.K, "0"))),
            Map.entry("brutaria", List.of(
                    item("Pâine albă feliată 500 g", "H87", "buc", "6.50", VatCategory.S, "11"),
                    item("Cozonac cu nucă 1 kg", "H87", "buc", "38.00", VatCategory.S, "11"),
                    item("Covrigi cu susan", "H87", "buc", "2.20", VatCategory.S, "11"),
                    item("Ambalaj cadou carton", "H87", "buc", "4.00", VatCategory.S, "21"))),
            Map.entry("consult", List.of(
                    item("Servicii contabilitate lunară", "MON", "lună", "750.00", VatCategory.O, null),
                    item("Întocmire bilanț anual", "C62", "serv", "1200.00", VatCategory.O, null),
                    item("Consultanță fiscală", "HUR", "ore", "150.00", VatCategory.O, null))),
            Map.entry("lemn", List.of(
                    item("Cherestea brad 50x100 mm", "MTQ", "m3", "1450.00", VatCategory.AE, "0"),
                    item("Grinzi stejar 150x150 mm", "MTQ", "m3", "3200.00", VatCategory.AE, "0"))),
            Map.entry("lemn-eu", List.of(
                    item("Solid oak dining table / Masă stejar masiv", "H87", "pcs", "820.00", VatCategory.K, "0"),
                    item("Beech wood chair / Scaun lemn fag", "H87", "pcs", "95.00", VatCategory.K, "0"))),
            Map.entry("dunarea", List.of(
                    item("Transport marfă Galați – București", "C62", "cursă", "2400.00", VatCategory.S, "21"),
                    item("Manipulare paleți", "H87", "buc", "35.00", VatCategory.S, "21"),
                    item("Depozitare (zile-palet)", "DAY", "zile", "4.50", VatCategory.S, "21"))),
            Map.entry("dunarea-eu", List.of(
                    item("International road freight Galați – Győr", "C62", "trip", "1850.00", VatCategory.K, "0"),
                    item("Waiting time at loading", "HUR", "h", "25.00", VatCategory.K, "0"))),
            Map.entry("labuta", List.of(
                    item("Consult veterinar câine pază", "C62", "serv", "150.00", VatCategory.O, null),
                    item("Vaccin antirabic", "H87", "buc", "80.00", VatCategory.O, null),
                    item("Deparazitare internă", "H87", "buc", "45.00", VatCategory.O, null))),
            Map.entry("arcadia", List.of(
                    item("Dezvoltare software", "HUR", "ore", "220.00", VatCategory.S, "21"),
                    item("Licență Arcadia CRM – abonament lunar", "MON", "lună", "590.00", VatCategory.S, "21"),
                    item("Mentenanță aplicație", "MON", "lună", "1200.00", VatCategory.S, "21"))),
            Map.entry("arcadia-eu", List.of(
                    item("Software development services", "HUR", "h", "45.00", VatCategory.K, "0"),
                    item("Cloud hosting management", "MON", "month", "310.00", VatCategory.K, "0"))),
            Map.entry("ferma", List.of(
                    item("Grâu panificație", "TNE", "t", "1180.00", VatCategory.AE, "0"),
                    item("Porumb boabe", "TNE", "t", "960.00", VatCategory.AE, "0"),
                    item("Semințe floarea-soarelui", "KGM", "kg", "4.20", VatCategory.S, "11"))),
            Map.entry("solar", List.of(
                    item("Panou fotovoltaic 450 W", "H87", "buc", "690.00", VatCategory.S, "21"),
                    item("Invertor hibrid 10 kW", "H87", "buc", "6900.00", VatCategory.S, "21"),
                    item("Montaj sistem fotovoltaic", "C62", "serv", "4800.00", VatCategory.S, "21"),
                    item("Cablu solar 6 mm²", "MTR", "m", "7.90", VatCategory.S, "21"))),
            Map.entry("solar-eur", List.of(
                    item("Panou fotovoltaic 450 W", "H87", "buc", "138.00", VatCategory.S, "21"),
                    item("Invertor hibrid 10 kW", "H87", "buc", "1380.00", VatCategory.S, "21"))),
            Map.entry("pixel-eur", List.of(
                    item("Brand design package", "C62", "serv", "900.00", VatCategory.S, "21"),
                    item("UI design hours", "HUR", "ore", "36.00", VatCategory.S, "21"))));

    private static Item item(String d, String unit, String printed, String price, VatCategory cat, String rate) {
        return new Item(d, unit, printed, price, cat, rate);
    }

    /** seller, buyer, catalog key, currency, layout, pdf. */
    private static final Object[][] PLAN = {
            {LIVADA, BRUTARIA, "livada", "RON", "ro", false},
            {CARAMIDA, DUNAREA, "caramida", "RON", "scan", false},
            {PIXEL, ARCADIA, "pixel", "RON", "bilingual", true},
            {TESATORIA, LUMIERE, "tesatoria-eu", "EUR", "en", false},
            {BRUTARIA, LABUTA, "brutaria", "RON", "scan", false},
            {CONSULT, SOLAR, "consult", "RON", "email", false},
            {LEMN, CARAMIDA, "lemn", "RON", "ro", false},
            {DUNAREA, DUNA, "dunarea-eu", "EUR", "receipt", false},
            {ARCADIA, NORDLICHT, "arcadia-eu", "EUR", "en", false},
            {FERMA, BRUTARIA, "ferma", "RON", "bilingual", false},
            {SOLAR, LIVADA, "solar", "RON", "ro", true},
            {LABUTA, DUNAREA, "labuta", "RON", "pipes", false},
            {PIXEL, TESATORIA, "pixel-eur", "EUR", "bilingual", false},
            {BRUTARIA, ARCADIA, "brutaria", "RON", "email", false},
            {CARAMIDA, SOLAR, "caramida", "RON", "scan", false},
            {LIVADA, FERMA, "livada", "RON", "scan", false},
            {TESATORIA, PIXEL, "tesatoria", "RON", "pipes", false},
            {LEMN, LUMIERE, "lemn-eu", "EUR", "bilingual", false},
            {ARCADIA, LABUTA, "arcadia", "RON", "email", false},
            {DUNAREA, FERMA, "dunarea", "RON", "scan", false},
            {SOLAR, CARAMIDA, "solar-eur", "EUR", "en", true},
            {FERMA, LIVADA, "ferma", "RON", "scan", false},
            {CONSULT, LEMN, "consult", "RON", "ro", false},
            {PIXEL, BRUTARIA, "pixel", "RON", "receipt", false},
            {CARAMIDA, PIXEL, "caramida", "RON", "bilingual", false},
    };

    public static void main(String[] args) throws IOException {
        Path out = Path.of(args.length > 0 ? args[0] : "eval/golden");
        new GoldenSetGenerator().generate(out, args.length > 1 ? Path.of(args[1]) : null);
    }

    public void generate(Path out, Path ttfFont) throws IOException {
        Random rnd = new Random(20261121L);
        JsonMapper json = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
        Files.createDirectories(out.resolve("cases"));
        List<Map<String, Object>> manifest = new ArrayList<>();
        int n = 1;
        for (Object[] p : PLAN) {
            Case c = build(String.format("case-%02d", n++), (Co) p[0], (Co) p[1], (String) p[2], (String) p[3],
                    (String) p[4], (Boolean) p[5], rnd);
            Path dir = out.resolve("cases").resolve(c.id());
            Files.createDirectories(dir);
            String text = render(c, rnd);
            if (c.pdf() && ttfFont != null && Files.exists(ttfFont)) {
                writePdf(text, dir.resolve("input.pdf"), ttfFont);
            } else {
                Files.writeString(dir.resolve("input.txt"), text, StandardCharsets.UTF_8);
            }
            Files.writeString(dir.resolve("expected.json"), json.writeValueAsString(c.invoice()), StandardCharsets.UTF_8);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.id());
            m.put("layout", c.layout());
            m.put("input", c.pdf() && ttfFont != null && Files.exists(ttfFont) ? "input.pdf" : "input.txt");
            m.put("tags", c.tags());
            manifest.add(m);
        }
        Files.writeString(out.resolve("manifest.json"), json.writeValueAsString(manifest), StandardCharsets.UTF_8);
        List<CompanyInfo> ro = COMPANIES.stream().filter(co -> co.cui() != null).map(Co::info).toList();
        Files.writeString(out.resolve("companies.json"), json.writeValueAsString(ro), StandardCharsets.UTF_8);
    }

    private Case build(String id, Co seller, Co buyer, String catalogKey, String currency, String layout, boolean pdf,
                       Random rnd) {
        List<Item> catalog = new ArrayList<>(CATALOG.get(catalogKey));
        int count = catalog.size() == 1 ? 1 : Math.min(catalog.size(), 2 + rnd.nextInt(catalog.size() - 1));
        if (layout.equals("receipt") && catalog.size() >= 3) {
            count = Math.max(count, 3);
        }
        List<InvoiceLine> lines = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Item it = catalog.get(i);
            BigDecimal qty = quantity(it, rnd);
            BigDecimal price = new BigDecimal(it.price());
            lines.add(new InvoiceLine(it.description(), qty, it.unitCode(), price,
                    InvoiceMath.money(qty.multiply(price)), it.cat(), it.rate() == null ? null : new BigDecimal(it.rate())));
        }
        List<VatSubtotal> breakdown = InvoiceMath.breakdown(lines, EXEMPTIONS);
        boolean foreignCurrency = !currency.equals("RON");
        Totals totals = InvoiceMath.totals(lines, breakdown, foreignCurrency ? EUR_RON : null);
        LocalDate issue = LocalDate.of(2026, 9, 1).plusDays(rnd.nextInt(80));
        LocalDate due = issue.plusDays(rnd.nextBoolean() ? 15 : 30);
        String number = series(seller) + String.format("%04d", 40 + rnd.nextInt(900));
        boolean intraEu = breakdown.stream().anyMatch(b -> b.category() == VatCategory.K);
        Party buyerParty = buyer.party(false);
        if (!seller.vat()) {
            // BR-O-02: with category O the buyer is identified by its CUI, not by a VAT id.
            buyerParty = new Party(buyerParty.name(), null, buyer.cui(), buyerParty.address());
        }
        Invoice inv = new Invoice(number, issue, due, "380", currency, foreignCurrency ? "RON" : null,
                seller.party(false), buyerParty, lines, breakdown, totals, null,
                intraEu ? new Invoice.Delivery(issue, buyer.address().countryCode()) : null);

        List<String> tags = new ArrayList<>();
        tags.add(layout);
        if (pdf) tags.add("pdf");
        if (foreignCurrency) tags.add("foreign-currency");
        if (breakdown.size() > 1) tags.add("multi-rate");
        breakdown.forEach(b -> tags.add("vat-" + b.category().name().toLowerCase(Locale.ROOT)));
        if ("RO-B".equals(seller.address().subdivision()) || "RO-B".equals(buyer.address().subdivision())) tags.add("bucharest");
        if (!seller.vat()) tags.add("non-vat-seller");
        if (buyer.vatIdForeign() != null) tags.add("eu-buyer");
        return new Case(id, seller, buyer, currency, layout, pdf, lines, inv, tags.stream().distinct().toList());
    }

    private static BigDecimal quantity(Item it, Random rnd) {
        return switch (it.unitCode()) {
            case "KGM" -> BigDecimal.valueOf(50 + rnd.nextInt(400));
            case "MTR" -> BigDecimal.valueOf(10 + rnd.nextInt(300));
            case "MTQ", "TNE" -> new BigDecimal(String.valueOf(2 + rnd.nextInt(30))).add(rnd.nextBoolean() ? new BigDecimal("0.5") : BigDecimal.ZERO);
            case "HUR" -> BigDecimal.valueOf(4 + rnd.nextInt(60));
            case "DAY" -> BigDecimal.valueOf(20 + rnd.nextInt(200));
            case "MON", "C62" -> BigDecimal.valueOf(1 + rnd.nextInt(3));
            default -> BigDecimal.valueOf(1 + rnd.nextInt(120));
        };
    }

    private static String series(Co seller) {
        return switch (seller.key()) {
            case "livada" -> "LVA-2026-";
            case "caramida" -> "CAB ";
            case "pixel" -> "SPN";
            case "tesatoria" -> "TM-EXP-";
            case "brutaria" -> "BSA ";
            case "consult" -> "CFD-";
            case "lemn" -> "ALB/";
            case "dunarea" -> "LDT-";
            case "labuta" -> "VET ";
            case "arcadia" -> "ARC-INV-";
            case "ferma" -> "FCB ";
            default -> "ESV-";
        };
    }

    // ---------------- rendering ----------------

    private static final DateTimeFormatter RO_DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final String[] RO_MONTHS = {"ianuarie", "februarie", "martie", "aprilie", "mai", "iunie", "iulie",
            "august", "septembrie", "octombrie", "noiembrie", "decembrie"};

    static String ro(BigDecimal v) {
        var nf = java.text.NumberFormat.getNumberInstance(Locale.forLanguageTag("ro-RO"));
        nf.setMinimumFractionDigits(2);
        nf.setMaximumFractionDigits(2);
        return nf.format(v);
    }

    static String en(BigDecimal v) {
        var nf = java.text.NumberFormat.getNumberInstance(Locale.US);
        nf.setMinimumFractionDigits(2);
        nf.setMaximumFractionDigits(2);
        return nf.format(v);
    }

    static String qty(BigDecimal q) {
        BigDecimal s = q.stripTrailingZeros();
        return (s.scale() < 0 ? s.setScale(0) : s).toPlainString();
    }

    static String roQty(BigDecimal q) {
        return qty(q).replace('.', ',');
    }

    private String render(Case c, Random rnd) {
        return switch (c.layout()) {
            case "ro" -> renderRo(c);
            case "en" -> renderEn(c);
            case "bilingual" -> renderBilingual(c);
            case "pipes" -> renderPipes(c);
            case "email" -> renderEmail(c);
            case "receipt" -> renderReceipt(c);
            case "scan" -> renderScan(c, rnd);
            default -> throw new IllegalArgumentException(c.layout());
        };
    }

    private static Item itemOf(Case c, InvoiceLine l) {
        return CATALOG.values().stream().flatMap(List::stream)
                .filter(i -> i.description().equals(l.description())).findFirst().orElseThrow();
    }

    private static String rateLabel(InvoiceLine l) {
        return switch (l.vatCategory()) {
            case S -> qty(l.vatRate()) + "%";
            case AE -> "TI";
            case K -> "0% (scutit)";
            case O -> "-";
            default -> "0%";
        };
    }

    private static String vatFooter(Case c, boolean english) {
        StringBuilder sb = new StringBuilder();
        for (VatSubtotal b : c.invoice().vatBreakdown()) {
            switch (b.category()) {
                case AE -> sb.append(english ? "Reverse charge (taxare inversă) - VAT to be accounted for by the customer.\n"
                        : "Taxare inversă conform art. 331 din Codul fiscal.\n");
                case K -> {
                    sb.append(english ? "Intra-community supply exempt from VAT, art. 294(2)(a) Romanian Fiscal Code / art. 138 Directive 2006/112/EC.\n"
                            : "Livrare intracomunitară scutită de TVA, art. 294 alin. (2) lit. a) Cod fiscal.\n");
                    var d = c.invoice().delivery();
                    sb.append(english ? "Delivered on " + d.date() + " to " + d.countryCode() + ".\n"
                            : "Data livrării: " + RO_DATE.format(d.date()) + ", țara de livrare: " + d.countryCode() + ".\n");
                }
                case O -> sb.append(english ? "Supplier not registered for VAT.\n" : "Furnizorul nu este înregistrat în scopuri de TVA.\n");
                default -> {
                }
            }
        }
        return sb.toString();
    }

    private String renderRo(Case c) {
        Invoice inv = c.invoice();
        StringBuilder sb = new StringBuilder();
        sb.append("FACTURĂ\n");
        sb.append("Seria și nr.: ").append(inv.number()).append("    Data emiterii: ").append(RO_DATE.format(inv.issueDate())).append('\n');
        if (inv.dueDate() != null) sb.append("Termen de plată: ").append(RO_DATE.format(inv.dueDate())).append('\n');
        sb.append("Moneda: ").append(inv.currency()).append("\n\n");
        party(sb, "FURNIZOR", c.seller(), false, "CIF", "Reg. Com.", "Sediul");
        party(sb, "CUMPĂRĂTOR", c.buyer(), false, "CIF", "Reg. Com.", "Sediul");
        sb.append("Nr. Denumire produse/servicii                 U.M.   Cant.      Preț unitar   Valoare      TVA\n");
        int i = 1;
        for (InvoiceLine l : inv.lines()) {
            sb.append(String.format("%-3d %-44s %-6s %-10s %-13s %-12s %s\n", i++, l.description(),
                    itemOf(c, l).printedUnit(), roQty(l.quantity()), ro(l.unitPrice()), ro(l.netAmount()), rateLabel(l)));
        }
        sb.append('\n');
        Totals t = inv.totals();
        sb.append("Total fără TVA: ").append(ro(t.taxExclusive())).append(' ').append(inv.currency()).append('\n');
        for (VatSubtotal b : inv.vatBreakdown()) {
            if (b.category() == VatCategory.S) {
                sb.append("TVA ").append(qty(b.rate())).append("% (bază ").append(ro(b.taxableAmount())).append("): ")
                        .append(ro(b.taxAmount())).append('\n');
            }
        }
        sb.append("Total TVA: ").append(ro(t.vatAmount())).append('\n');
        sb.append("TOTAL DE PLATĂ: ").append(ro(t.payable())).append(' ').append(inv.currency()).append('\n');
        if (t.vatAmountTaxCurrency() != null) {
            sb.append("Curs BNR: 1 EUR = ").append(EUR_RON.toPlainString().replace('.', ',')).append(" lei; TVA în lei: ")
                    .append(ro(t.vatAmountTaxCurrency())).append('\n');
        }
        sb.append(vatFooter(c, false));
        sb.append("Factura circulă fără semnătură și ștampilă conform art. 319 alin. (29) Cod fiscal.\n");
        return sb.toString();
    }

    private String renderEn(Case c) {
        Invoice inv = c.invoice();
        StringBuilder sb = new StringBuilder();
        sb.append("INVOICE ").append(inv.number()).append('\n');
        sb.append("Date: ").append(inv.issueDate().format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH))).append('\n');
        if (inv.dueDate() != null) sb.append("Due: ").append(inv.dueDate()).append('\n');
        sb.append('\n');
        party(sb, "From", c.seller(), true, "VAT No", "Company reg.", "Address");
        party(sb, "Bill to", c.buyer(), true, "VAT No", "Company reg.", "Address");
        sb.append(String.format("%-46s %8s %6s %12s %12s %8s\n", "Description", "Qty", "Unit", "Unit price", "Amount", "VAT"));
        for (InvoiceLine l : inv.lines()) {
            sb.append(String.format("%-46s %8s %6s %12s %12s %8s\n", l.description(), qty(l.quantity()),
                    itemOf(c, l).printedUnit(), en(l.unitPrice()), en(l.netAmount()), rateLabel(l)));
        }
        Totals t = inv.totals();
        sb.append("\nSubtotal (").append(inv.currency()).append("): ").append(en(t.taxExclusive())).append('\n');
        sb.append("VAT: ").append(en(t.vatAmount())).append('\n');
        sb.append("Total due (").append(inv.currency()).append("): ").append(en(t.payable())).append('\n');
        if (t.vatAmountTaxCurrency() != null) {
            sb.append("Exchange rate (BNR): 1 EUR = ").append(EUR_RON.toPlainString()).append(" RON. VAT in RON: ")
                    .append(en(t.vatAmountTaxCurrency())).append('\n');
        }
        sb.append(vatFooter(c, true));
        return sb.toString();
    }

    private String renderBilingual(Case c) {
        Invoice inv = c.invoice();
        StringBuilder sb = new StringBuilder();
        sb.append("FACTURA / INVOICE  nr. ").append(inv.number()).append('\n');
        sb.append("Data / Date: ").append(RO_DATE.format(inv.issueDate()));
        if (inv.dueDate() != null) sb.append("   Scadență / Due date: ").append(RO_DATE.format(inv.dueDate()));
        sb.append("\nMonedă / Currency: ").append(inv.currency()).append("\n\n");
        party(sb, "Furnizor / Supplier", c.seller(), false, "CUI / VAT ID", "Nr. ORC / Reg. no.", "Adresă / Address");
        party(sb, "Client / Customer", c.buyer(), false, "CUI / VAT ID", "Nr. ORC / Reg. no.", "Adresă / Address");
        int i = 1;
        for (InvoiceLine l : inv.lines()) {
            sb.append(i++).append(". ").append(l.description()).append('\n');
            sb.append("   ").append(roQty(l.quantity())).append(' ').append(itemOf(c, l).printedUnit()).append(" x ")
                    .append(ro(l.unitPrice())).append(" = ").append(ro(l.netAmount())).append("   TVA/VAT ")
                    .append(rateLabel(l)).append('\n');
        }
        Totals t = inv.totals();
        sb.append("\nBază impozabilă / Net: ").append(ro(t.taxExclusive())).append('\n');
        sb.append("TVA / VAT: ").append(ro(t.vatAmount())).append('\n');
        sb.append("Total / Grand total: ").append(ro(t.payable())).append(' ').append(inv.currency()).append('\n');
        if (t.vatAmountTaxCurrency() != null) {
            sb.append("Curs / Rate 1 EUR = ").append(EUR_RON.toPlainString().replace('.', ',')).append(" RON;  TVA în lei / VAT in RON: ")
                    .append(ro(t.vatAmountTaxCurrency())).append('\n');
        }
        sb.append(vatFooter(c, false));
        return sb.toString();
    }

    private String renderPipes(Case c) {
        Invoice inv = c.invoice();
        StringBuilder sb = new StringBuilder();
        sb.append("# Factura fiscala ").append(inv.number()).append("\n\n");
        sb.append("| Câmp | Valoare |\n|---|---|\n");
        sb.append("| Data | ").append(inv.issueDate()).append(" |\n");
        if (inv.dueDate() != null) sb.append("| Scadenta | ").append(inv.dueDate()).append(" |\n");
        sb.append("| Furnizor | ").append(c.seller().name()).append(", CIF ").append(c.seller().printedCui())
                .append(regCom(c.seller(), ", ")).append(", ").append(c.seller().printedAddress()).append(" |\n");
        sb.append("| Client | ").append(c.buyer().name()).append(", CIF ").append(c.buyer().printedCui())
                .append(regCom(c.buyer(), ", ")).append(", ").append(c.buyer().printedAddress()).append(" |\n\n");
        sb.append("| # | Produs | UM | Cant | Pret | Valoare | Cota TVA |\n|---|---|---|---|---|---|---|\n");
        int i = 1;
        for (InvoiceLine l : inv.lines()) {
            sb.append("| ").append(i++).append(" | ").append(l.description()).append(" | ").append(itemOf(c, l).printedUnit())
                    .append(" | ").append(roQty(l.quantity())).append(" | ").append(ro(l.unitPrice())).append(" | ")
                    .append(ro(l.netAmount())).append(" | ").append(rateLabel(l)).append(" |\n");
        }
        Totals t = inv.totals();
        sb.append("\n**Total net:** ").append(ro(t.taxExclusive())).append(" lei  \n");
        sb.append("**TVA:** ").append(ro(t.vatAmount())).append(" lei  \n");
        sb.append("**Total:** ").append(ro(t.payable())).append(" lei\n\n");
        sb.append(vatFooter(c, false));
        return sb.toString();
    }

    private String renderEmail(Case c) {
        Invoice inv = c.invoice();
        StringBuilder sb = new StringBuilder();
        sb.append("Subiect: Factura ").append(inv.number()).append(" - ").append(c.seller().shortName()).append("\n\n");
        sb.append("Bună ziua,\n\nVă transmitem factura nr. ").append(inv.number()).append(" din ")
                .append(inv.issueDate().getDayOfMonth()).append(' ').append(RO_MONTHS[inv.issueDate().getMonthValue() - 1])
                .append(' ').append(inv.issueDate().getYear()).append(", emisă de ").append(c.seller().name())
                .append(" (CIF ").append(c.seller().printedCui()).append(regCom(c.seller(), ", ")).append(", ")
                .append(c.seller().printedAddress()).append(") către ").append(c.buyer().shortName())
                .append(" (CIF ").append(c.buyer().printedCui()).append(", ").append(c.buyer().printedAddress()).append(").\n\n");
        sb.append("Detalii:\n");
        for (InvoiceLine l : inv.lines()) {
            sb.append("  - ").append(l.description()).append(": ").append(roQty(l.quantity())).append(' ')
                    .append(itemOf(c, l).printedUnit()).append(" la ").append(ro(l.unitPrice())).append(" lei = ")
                    .append(ro(l.netAmount())).append(" lei");
            sb.append(l.vatCategory() == VatCategory.S ? " + TVA " + qty(l.vatRate()) + "%" : "").append('\n');
        }
        Totals t = inv.totals();
        sb.append("\nValoare fără TVA: ").append(ro(t.taxExclusive())).append(" lei, TVA: ").append(ro(t.vatAmount()))
                .append(" lei, total de plată: ").append(ro(t.payable())).append(" lei");
        if (inv.dueDate() != null) {
            sb.append(", scadentă la ").append(RO_DATE.format(inv.dueDate()));
        }
        sb.append(".\n").append(vatFooter(c, false)).append("\nCu stimă,\nDepartamentul financiar, ").append(c.seller().shortName()).append('\n');
        return sb.toString();
    }

    private String renderReceipt(Case c) {
        Invoice inv = c.invoice();
        boolean english = !inv.currency().equals("RON");
        StringBuilder sb = new StringBuilder();
        sb.append(c.seller().name().toUpperCase(Locale.ROOT)).append('\n').append(c.seller().printedAddress()).append('\n');
        sb.append("CIF: ").append(spaced(c.seller().printedCui())).append(regCom(c.seller(), "  ")).append('\n');
        sb.append("--------------------------------------------\n");
        sb.append(english ? "INVOICE no. " : "FACTURA nr. ").append(inv.number()).append("  /  ").append(RO_DATE.format(inv.issueDate())).append('\n');
        sb.append(english ? "Customer: " : "Client: ").append(c.buyer().name()).append('\n');
        sb.append("CIF: ").append(c.buyer().printedCui()).append('\n').append(c.buyer().printedAddress()).append('\n');
        sb.append("--------------------------------------------\n");
        for (InvoiceLine l : inv.lines()) {
            sb.append(l.description()).append('\n');
            String amount = english ? en(l.netAmount()) : ro(l.netAmount());
            String price = english ? en(l.unitPrice()) : ro(l.unitPrice());
            sb.append(String.format("   %s %s x %s %28s %s\n", english ? qty(l.quantity()) : roQty(l.quantity()),
                    itemOf(c, l).printedUnit(), price, amount, rateLabel(l)));
        }
        sb.append("--------------------------------------------\n");
        Totals t = inv.totals();
        String cur = inv.currency();
        sb.append("SUBTOTAL ").append(english ? en(t.taxExclusive()) : ro(t.taxExclusive())).append(' ').append(cur).append('\n');
        for (VatSubtotal b : inv.vatBreakdown()) {
            if (b.category() == VatCategory.S) {
                sb.append("TVA ").append(qty(b.rate())).append("%  ").append(english ? en(b.taxAmount()) : ro(b.taxAmount())).append('\n');
            }
        }
        sb.append("TOTAL ").append(english ? en(t.payable()) : ro(t.payable())).append(' ').append(cur).append('\n');
        if (inv.dueDate() != null) sb.append(english ? "Payment due: " : "Scadență: ").append(RO_DATE.format(inv.dueDate())).append('\n');
        if (t.vatAmountTaxCurrency() != null) {
            sb.append("1 EUR = ").append(EUR_RON.toPlainString()).append(" RON (BNR); VAT/TVA RON ").append(en(t.vatAmountTaxCurrency())).append('\n');
        }
        sb.append(vatFooter(c, english));
        return sb.toString();
    }

    /**
     * An OCR'd scan: labels with letter swaps, a short trade name instead of the registered one, the CUI without
     * the RO prefix plus a separate "Atribut fiscal: RO" line (real Romanian practice), a buyer written without
     * diacritics, descriptions that wrap, line columns in a different order, spaces as thousands separators,
     * dates with slashes and a due date given as "N zile de la emitere".
     */
    private String renderScan(Case c, Random rnd) {
        Invoice inv = c.invoice();
        StringBuilder sb = new StringBuilder();
        DateTimeFormatter slash = DateTimeFormatter.ofPattern("dd/MM/yyyy");
        sb.append("F A C T U R A        Nr. ").append(inv.number()).append("\n");
        sb.append("Data emiter11: ").append(slash.format(inv.issueDate())).append("\n\n");
        Co s = c.seller();
        sb.append("Furn1zor: ").append(s.shortName()).append('\n');
        sb.append("C.U.I.: ").append(s.cui()).append('\n');
        if (s.vat()) sb.append("Atribut fiscal: RO\n");
        sb.append("Nr.Reg.Com.: ").append(s.regCom()).append('\n');
        sb.append("Sed1u: ").append(s.printedAddress()).append("\n\n");
        Co b = c.buyer();
        sb.append("Cumparator: ").append(stripDiacritics(b.name()).replace("S.R.L.", "SRL").replace("S.A.", "SA")).append('\n');
        sb.append("CIF ").append(b.printedCui()).append("  ").append(stripDiacritics(b.printedAddress())).append("\n\n");
        int n = 1;
        for (InvoiceLine l : inv.lines()) {
            String d = l.description();
            int cut = d.length() > 24 ? d.lastIndexOf(' ', 24) : -1;
            sb.append(n++).append(") ").append(cut > 0 ? d.substring(0, cut) : d).append('\n');
            if (cut > 0) sb.append("    ").append(d.substring(cut + 1)).append('\n');
            String vat = switch (l.vatCategory()) {
                case S -> "TVA " + qty(l.vatRate());
                case AE -> "TVA: taxare inversa";
                default -> "TVA -";
            };
            sb.append("    val. ").append(spaced(l.netAmount())).append("  | cant. ").append(roQty(l.quantity()))
                    .append(' ').append(itemOf(c, l).printedUnit()).append("  | p.u. ").append(spaced(l.unitPrice()))
                    .append("  | ").append(vat).append('\n');
        }
        Totals t = inv.totals();
        sb.append("\nT0TAL fara TVA ........ ").append(spaced(t.taxExclusive())).append('\n');
        sb.append("TVA ................... ").append(spaced(t.vatAmount())).append('\n');
        sb.append("T0TAL DE PLATA (le1) .. ").append(spaced(t.payable())).append("\n\n");
        long days = java.time.temporal.ChronoUnit.DAYS.between(inv.issueDate(), inv.dueDate());
        sb.append("Termen de plata: ").append(days).append(" zile de la emitere\n");
        sb.append(stripDiacritics(vatFooter(c, false)));
        return sb.toString();
    }

    private static String spaced(BigDecimal v) {
        return ro(v).replace('.', ' ');
    }

    private static String stripDiacritics(String s) {
        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }

    /** "RO 9100 0012 31": the kind of spacing people type, which the agent must undo. */
    private static String spaced(String cui) {
        if (!cui.startsWith("RO")) {
            return cui;
        }
        String d = cui.substring(2);
        StringBuilder sb = new StringBuilder("RO ");
        for (int i = 0; i < d.length(); i++) {
            if (i > 0 && i % 4 == 0) sb.append(' ');
            sb.append(d.charAt(i));
        }
        return sb.toString();
    }

    private static String regCom(Co co, String sep) {
        return co.regCom() == null ? "" : sep + "Reg. Com. " + co.regCom();
    }

    private static void party(StringBuilder sb, String title, Co co, boolean english, String cuiLabel, String regLabel,
                              String addrLabel) {
        sb.append(title).append(": ").append(co.name()).append('\n');
        sb.append("  ").append(cuiLabel).append(": ").append(co.printedCui()).append('\n');
        if (co.regCom() != null) sb.append("  ").append(regLabel).append(": ").append(co.regCom()).append('\n');
        sb.append("  ").append(addrLabel).append(": ").append(co.printedAddress()).append("\n\n");
    }

    // ---------------- PDF ----------------

    private static void writePdf(String text, Path file, Path ttf) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            var font = PDType0Font.load(doc, ttf.toFile());
            float size = 8.5f;
            float leading = 11.5f;
            List<String> lines = List.of(text.split("\n", -1));
            int i = 0;
            while (i < lines.size()) {
                PDPage page = new PDPage(PDRectangle.A4);
                doc.addPage(page);
                try (var cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(font, size);
                    cs.setLeading(leading);
                    cs.newLineAtOffset(40, PDRectangle.A4.getHeight() - 50);
                    float y = PDRectangle.A4.getHeight() - 50;
                    while (i < lines.size() && y > 50) {
                        cs.showText(lines.get(i++).replace("\t", "    "));
                        cs.newLine();
                        y -= leading;
                    }
                    cs.endText();
                }
            }
            doc.getDocumentInformation().setTitle("Synthetic test invoice (fictional data)");
            doc.save(file.toFile());
        }
    }

    static BigDecimal round(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }
}
