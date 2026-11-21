package ro.einvoice.validation;

/**
 * One broken business rule.
 *
 * @param ruleId   rule identifier, e.g. {@code BR-CO-10}
 * @param severity fatal rules make the invoice invalid
 * @param location where it happened, e.g. {@code InvoiceLine[2]/BT-131}
 * @param message  what is wrong, in plain words, with the expected value when there is one
 */
public record Violation(String ruleId, Severity severity, String location, String message) {

    public enum Severity { FATAL, WARNING }

    @Override
    public String toString() {
        return "[" + ruleId + "] " + location + ": " + message;
    }
}
