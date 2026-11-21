package ro.einvoice.registry;

/** Outcome of a registry lookup. */
public sealed interface LookupResult {

    record Found(CompanyInfo company) implements LookupResult {
    }

    record NotFound(String cui) implements LookupResult {
    }

    /** The input is not a CUI (wrong length, letters, bad check digit): no network call was made. */
    record InvalidCui(String input, String reason) implements LookupResult {
    }

    /** The registry could not answer (timeout, HTTP error); the caller may continue without it. */
    record Unavailable(String reason) implements LookupResult {
    }
}
