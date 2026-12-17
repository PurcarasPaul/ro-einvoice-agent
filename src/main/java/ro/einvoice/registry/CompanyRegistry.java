package ro.einvoice.registry;

import ro.einvoice.validation.RomanianCui;

/**
 * Looks up Romanian companies by CUI. Two implementations: the live ANAF web service and a fixture file
 * used by the evals, so that eval runs are deterministic and never send synthetic CUIs to ANAF.
 */
public sealed interface CompanyRegistry permits AnafCompanyRegistry, FixtureCompanyRegistry {

    LookupResult lookup(String cui);

    /** Shared input check: no lookup is made for something that is not a valid CUI. */
    static LookupResult.InvalidCui checkInput(String raw) {
        var digits = RomanianCui.normalize(raw);
        if (digits.isEmpty()) {
            return new LookupResult.InvalidCui(raw, "a CUI is 2-10 digits with no leading zero, optionally prefixed with RO");
        }
        if (!RomanianCui.isValid(digits.get())) {
            return new LookupResult.InvalidCui(raw, "the check digit is wrong (possible typo or OCR error)");
        }
        return null;
    }
}
