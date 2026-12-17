package ro.einvoice.validation;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

/**
 * ANAF's free public e-Factura validator ({@code /prod/FCTEL/rest/validare/FACT1}), which runs the official
 * EN 16931 + CIUS-RO Schematron plus ANAF's own identification checks. No authentication. Used to check
 * the local validator, never on real invoices of third parties. Calls are spaced by {@code minInterval}.
 */
public final class AnafOfficialValidator {

    public static final String ENDPOINT = "https://webservicesp.anaf.ro/prod/FCTEL/rest/validare/FACT1";

    /** {@code ok} is ANAF's {@code "stare":"ok"}; messages are ANAF's error texts. */
    public record Result(boolean ok, List<String> messages, String error) {
    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final Duration minInterval;
    private final ReentrantLock lock = new ReentrantLock();
    private long last;

    public AnafOfficialValidator(Duration minInterval) {
        this.minInterval = minInterval;
    }

    public Result validate(String xml) {
        lock.lock();
        try {
            long wait = minInterval.toNanos() - (System.nanoTime() - last);
            if (last != 0 && wait > 0) {
                Thread.sleep(Duration.ofNanos(wait));
            }
            HttpRequest req = HttpRequest.newBuilder(URI.create(ENDPOINT))
                    .timeout(Duration.ofSeconds(30))
                    .header("Content-Type", "text/plain")
                    .POST(HttpRequest.BodyPublishers.ofString(xml, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            last = System.nanoTime();
            return parse(resp.statusCode(), resp.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(false, List.of(), "interrupted");
        } catch (Exception e) {
            last = System.nanoTime();
            return new Result(false, List.of(), "ANAF validator unavailable: " + e.getClass().getSimpleName());
        } finally {
            lock.unlock();
        }
    }

    /** Reads ANAF's answer; one without a "stare" (an error page, an outage) is an error, not a rejection. */
    public static Result parse(int status, String body) {
        JsonNode root = JSON.readTree(body);
        if (root.path("stare").isMissingNode()) {
            return new Result(false, List.of(), "ANAF validator gave no verdict (HTTP " + status + ")");
        }
        List<String> messages = new ArrayList<>();
        root.path("Messages").forEach(m -> messages.add(m.path("message").asString()));
        return new Result("ok".equals(root.path("stare").asString()), messages, null);
    }

    /** "[BR-CO-10] Sum of Invoice line net amount..." from ANAF's long message, cut to {@code max} characters. */
    public static String summary(String message, int max) {
        int i = message.indexOf("textEroare=");
        String text = i < 0 ? message : message.substring(i + 11);
        int end = text.indexOf("; expresieValidata=");
        text = (end < 0 ? text : text.substring(0, end)).replaceAll("^\\[[^]]*]\\s*-?\\s*", "").strip();
        String s = "[" + code(message) + "] " + text;
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }

    /** Pulls the rule code out of an ANAF message: "codEroare=BR-CO-25; ..." gives "BR-CO-25". */
    public static String code(String message) {
        int i = message.indexOf("codEroare=");
        if (i < 0) {
            return "?";
        }
        int end = message.indexOf(';', i);
        return message.substring(i + 10, end < 0 ? message.length() : end).strip();
    }
}
