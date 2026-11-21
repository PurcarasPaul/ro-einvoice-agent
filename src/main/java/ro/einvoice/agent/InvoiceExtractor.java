package ro.einvoice.agent;

/** Turns a supplier invoice into validated CIUS-RO data. Implemented by the Claude agent and by an offline baseline. */
public interface InvoiceExtractor {

    /** Short name used in reports, e.g. the model id or {@code heuristic-baseline}. */
    String name();

    ExtractionResult extract(DocumentInput document);
}
