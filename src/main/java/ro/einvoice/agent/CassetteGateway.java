package ro.einvoice.agent;

import com.anthropic.core.ObjectMappers;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Record/replay for model calls, keyed by the SHA-256 of the canonical request body.
 * <p>
 * Because the key covers the whole request (model, system prompt, tools, every message so far), a change to
 * the prompt, the tool schema or the validator's error text changes the key and the replay fails loudly with
 * {@link CassetteMissException}. That is the point: a recorded eval can only pass for the exact code that
 * produced the recording, so prompt regressions cannot hide behind stale cassettes. Re-record with a key.
 */
public final class CassetteGateway implements ClaudeGateway {

    public enum Mode {
        /** Only recorded responses; a miss is an error. Used by CI. */
        REPLAY,
        /** Always call the model and (over)write the recording. */
        RECORD
    }

    private static final JsonMapper SDK_JSON = ObjectMappers.jsonMapper();
    private static final ObjectMapper CANONICAL = SDK_JSON.copy()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    private static final ObjectMapper PRETTY = SDK_JSON.copy().configure(SerializationFeature.INDENT_OUTPUT, true);

    private final Path dir;
    private final Mode mode;
    private final ClaudeGateway live;

    public CassetteGateway(Path dir, Mode mode, ClaudeGateway live) {
        this.dir = dir;
        this.mode = mode;
        this.live = live;
        if (mode == Mode.RECORD && live == null) {
            throw new IllegalArgumentException("RECORD mode needs a live gateway");
        }
    }

    @Override
    public Exchange send(MessageCreateParams params) {
        String key = key(params);
        Path file = dir.resolve(key.substring(0, 20) + ".json");
        if (mode == Mode.REPLAY) {
            if (!Files.exists(file)) {
                throw new CassetteMissException(key, file);
            }
            return read(file);
        }
        Exchange ex = live.send(params);
        write(file, key, params, ex);
        return ex;
    }

    /** Canonical request body: map keys sorted at every level, so the hash does not depend on field order. */
    static String key(MessageCreateParams params) {
        try {
            String raw = SDK_JSON.writeValueAsString(params._body());
            Object tree = CANONICAL.readValue(raw, Object.class);
            byte[] canonical = CANONICAL.writeValueAsBytes(tree);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical));
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Cannot hash request", e);
        }
    }

    private static Exchange read(Path file) {
        try {
            JsonNode root = SDK_JSON.readTree(Files.readString(file, StandardCharsets.UTF_8));
            Message message = SDK_JSON.treeToValue(root.get("response"), Message.class);
            return new Exchange(message, root.path("latencyMs").asLong(), true);
        } catch (IOException e) {
            throw new UncheckedIOException("Corrupt cassette " + file, e);
        }
    }

    private static void write(Path file, String key, MessageCreateParams params, Exchange ex) {
        try {
            Files.createDirectories(file.getParent());
            ObjectNode root = SDK_JSON.createObjectNode();
            root.put("key", key);
            root.put("model", params.model().asString());
            root.put("latencyMs", ex.latencyMs());
            root.set("request", SDK_JSON.valueToTree(params._body()));
            root.set("response", SDK_JSON.valueToTree(ex.message()));
            Files.writeString(file, PRETTY.writeValueAsString(root), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write cassette " + file, e);
        }
    }

    /** Thrown in REPLAY mode when no recording matches the request. */
    public static final class CassetteMissException extends RuntimeException {
        public CassetteMissException(String key, Path file) {
            super("No recorded response for request " + key.substring(0, 12) + " (expected " + file + "). "
                    + "The prompt, tools or conversation changed since the recording; re-record with --mode record.");
        }
    }
}
