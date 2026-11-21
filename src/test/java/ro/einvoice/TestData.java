package ro.einvoice;

import ro.einvoice.model.Invoice;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/** Access to the committed golden set. */
public final class TestData {

    public static final Path GOLDEN = Path.of("eval/golden");
    public static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    private TestData() {
    }

    public static List<Path> caseDirs() {
        try (Stream<Path> s = Files.list(GOLDEN.resolve("cases"))) {
            return s.filter(Files::isDirectory).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static Invoice expected(Path caseDir) {
        try {
            return JSON.readValue(Files.readString(caseDir.resolve("expected.json")), Invoice.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static Invoice expected(String caseId) {
        return expected(GOLDEN.resolve("cases").resolve(caseId));
    }
}
