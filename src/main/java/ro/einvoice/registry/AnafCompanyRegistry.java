package ro.einvoice.registry;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import ro.einvoice.model.Address;
import ro.einvoice.validation.RomanianCui;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ANAF's free public VAT-payer web service ({@code PlatitorTvaRest/v9/tva}): name, address, VAT status,
 * e-Factura registration, inactive status. No authentication.
 * <p>
 * ANAF allows at most 1 request per second per client and up to 100 CUIs per request. This client is
 * deliberately gentle: one request at a time, at least {@code minInterval} apart, and every answer
 * (found or not found) is cached for the life of the process.
 */
public final class AnafCompanyRegistry implements CompanyRegistry {

    public static final String DEFAULT_ENDPOINT = "https://webservicesp.anaf.ro/api/PlatitorTvaRest/v9/tva";
    private static final Pattern BUCHAREST_SECTOR = Pattern.compile("(?i)sector\\s*([1-6])");

    private final URI endpoint;
    private final HttpClient http;
    private final Duration minInterval;
    private final Clock clock;
    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<String, LookupResult> cache = new ConcurrentHashMap<>();
    private final ReentrantLock lock = new ReentrantLock();
    private long lastCallNanos = 0;

    public AnafCompanyRegistry() {
        this(URI.create(DEFAULT_ENDPOINT), Duration.ofMillis(1100), Clock.systemDefaultZone());
    }

    public AnafCompanyRegistry(URI endpoint, Duration minInterval, Clock clock) {
        this.endpoint = endpoint;
        this.minInterval = minInterval;
        this.clock = clock;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    @Override
    public LookupResult lookup(String raw) {
        var invalid = CompanyRegistry.checkInput(raw);
        if (invalid != null) {
            return invalid;
        }
        String cui = RomanianCui.normalize(raw).orElseThrow();
        LookupResult cached = cache.get(cui);
        if (cached != null) {
            return cached;
        }
        LookupResult result = call(cui);
        if (!(result instanceof LookupResult.Unavailable)) {
            cache.put(cui, result);
        }
        return result;
    }

    private LookupResult call(String cui) {
        lock.lock();
        try {
            long wait = minInterval.toNanos() - (System.nanoTime() - lastCallNanos);
            if (lastCallNanos != 0 && wait > 0) {
                Thread.sleep(Duration.ofNanos(wait));
            }
            LocalDate today = LocalDate.now(clock);
            String body = "[{\"cui\":" + Long.parseLong(cui) + ",\"data\":\"" + today + "\"}]";
            HttpRequest req = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "ro-einvoice-agent/0.1 (open source; +https://github.com)")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            lastCallNanos = System.nanoTime();
            // ANAF answers 404 with {"found":[],"notFound":[cui]} when the CUI is unknown.
            if (resp.statusCode() == 404 && resp.body() != null && resp.body().contains("notFound")) {
                return parse(cui, resp.body(), today);
            }
            if (resp.statusCode() != 200) {
                return new LookupResult.Unavailable("ANAF answered HTTP " + resp.statusCode());
            }
            return parse(cui, resp.body(), today);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new LookupResult.Unavailable("interrupted");
        } catch (Exception e) {
            lastCallNanos = System.nanoTime();
            return new LookupResult.Unavailable("ANAF did not answer: " + e.getClass().getSimpleName());
        } finally {
            lock.unlock();
        }
    }

    /** Parses a v9 response. Package-private for tests with a recorded response. */
    LookupResult parse(String cui, String body, LocalDate asOf) {
        JsonNode root = json.readTree(body);
        JsonNode found = root.path("found");
        if (!found.isArray()) { // an error body; calling it "not found" would also cache it
            return new LookupResult.Unavailable("ANAF sent an unexpected answer");
        }
        if (found.isEmpty()) {
            return new LookupResult.NotFound(cui);
        }
        JsonNode f = found.get(0);
        JsonNode general = f.path("date_generale");
        JsonNode seat = f.path("adresa_sediu_social");
        return new LookupResult.Found(new CompanyInfo(
                cui,
                text(general, "denumire"),
                f.path("inregistrare_scop_Tva").path("scpTVA").asBoolean(false),
                general.path("statusRO_e_Factura").asBoolean(false),
                f.path("stare_inactiv").path("statusInactivi").asBoolean(false),
                text(general, "nrRegCom"),
                address(seat, text(general, "adresa"), text(general, "codPostal")),
                "ANAF",
                asOf));
    }

    static Address address(JsonNode seat, String fallbackLine, String fallbackPostal) {
        String street = join(text(seat, "sdenumire_Strada"), text(seat, "snumar_Strada"), text(seat, "sdetalii_Adresa"));
        String county = text(seat, "scod_JudetAuto");
        String city = text(seat, "sdenumire_Localitate");
        if ("B".equalsIgnoreCase(county) && city != null) {
            Matcher m = BUCHAREST_SECTOR.matcher(city);
            city = m.find() ? "SECTOR" + m.group(1) : city;
        }
        String postal = text(seat, "scod_Postal");
        return new Address(
                street == null ? fallbackLine : street,
                city,
                county == null ? null : "RO-" + county.toUpperCase(),
                postal == null ? fallbackPostal : postal,
                "RO");
    }

    private static String join(String street, String number, String details) {
        if (street == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder(street);
        if (number != null) {
            sb.append(" nr. ").append(number);
        }
        if (details != null) {
            sb.append(", ").append(details);
        }
        return sb.toString();
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        if (v.isMissingNode() || v.isNull()) {
            return null;
        }
        String s = v.asString().strip();
        return s.isEmpty() ? null : s;
    }
}
