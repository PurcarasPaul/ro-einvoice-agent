package ro.einvoice.validation;

import java.util.List;

/** The outcome of validating one invoice. Valid means no fatal violations. */
public record ValidationReport(List<Violation> violations, int rulesChecked) {

    public ValidationReport {
        violations = List.copyOf(violations);
    }

    public boolean valid() {
        return violations.stream().noneMatch(v -> v.severity() == Violation.Severity.FATAL);
    }

    public List<Violation> fatal() {
        return violations.stream().filter(v -> v.severity() == Violation.Severity.FATAL).toList();
    }
}
