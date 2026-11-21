package ro.einvoice.agent;

import ro.einvoice.model.Invoice;
import ro.einvoice.validation.ValidationReport;

import java.util.List;

/**
 * Everything one extraction produced, including what it cost.
 *
 * @param status      how it ended
 * @param invoice     the last submitted invoice (may be invalid), or null
 * @param ublXml      UBL XML of {@code invoice}, or null
 * @param report      validation of {@code ublXml}, or null
 * @param submissions number of submit_invoice calls (1 = valid at the first try)
 * @param modelCalls  number of Messages API calls
 * @param usage       tokens over all calls
 * @param costUsd     list-price cost of those tokens
 * @param latencyMs   summed model latency (recorded latency when replayed)
 * @param trace       human-readable steps, for the CLI and the eval report
 * @param error       what went wrong when status is ERROR
 */
public record ExtractionResult(Status status, Invoice invoice, String ublXml, ValidationReport report,
                               int submissions, int modelCalls, TokenUsage usage, double costUsd, long latencyMs,
                               List<String> trace, String error) {

    public enum Status {
        /** The final UBL passed validation. */
        VALID,
        /** The agent used up its retries and the last submission still fails validation. */
        INVALID,
        /** The model stopped without submitting an invoice. */
        NO_SUBMISSION,
        /** An API error, a refusal or a replay miss. */
        ERROR
    }

    public ExtractionResult {
        trace = List.copyOf(trace);
    }
}
