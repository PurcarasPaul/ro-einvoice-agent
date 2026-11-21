package ro.einvoice.agent;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * A supplier invoice as the agent receives it: its text, and the PDF bytes when the source was a PDF.
 * A PDF with almost no extractable text (a scan) is sent to Claude as a native PDF document instead.
 */
public record DocumentInput(String name, String text, byte[] pdf) {

    private static final int MIN_TEXT_CHARS = 80;

    /** Line endings are normalised: the text is part of the recorded request, so CRLF vs LF must not matter. */
    public DocumentInput {
        text = text == null ? null : text.replace("\r\n", "\n");
    }

    public static DocumentInput ofText(String name, String text) {
        return new DocumentInput(name, text, null);
    }

    public static DocumentInput load(Path path) {
        try {
            String file = path.getFileName().toString();
            if (file.toLowerCase().endsWith(".pdf")) {
                byte[] bytes = Files.readAllBytes(path);
                try (var doc = Loader.loadPDF(bytes)) {
                    var stripper = new PDFTextStripper();
                    stripper.setSortByPosition(true);
                    return new DocumentInput(file, stripper.getText(doc), bytes);
                }
            }
            return ofText(file, Files.readString(path, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + path, e);
        }
    }

    /** True when the text layer is too thin to trust and the PDF itself should go to the model. */
    public boolean needsNativePdf() {
        return pdf != null && (text == null || text.strip().length() < MIN_TEXT_CHARS);
    }
}
