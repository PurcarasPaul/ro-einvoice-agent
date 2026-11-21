package ro.einvoice.ubl;

/** The input is not a readable UBL 2.1 Invoice. */
public class UblParseException extends RuntimeException {
    public UblParseException(String message, Throwable cause) {
        super(message, cause);
    }
}
