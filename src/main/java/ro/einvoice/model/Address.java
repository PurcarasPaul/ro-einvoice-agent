package ro.einvoice.model;

/**
 * Postal address (BG-5 / BG-8).
 *
 * @param street      street and number (BT-35 / BT-50)
 * @param city        city (BT-37 / BT-52); for Bucharest CIUS-RO wants SECTOR1..SECTOR6
 * @param subdivision ISO 3166-2 country subdivision (BT-39 / BT-54), e.g. {@code RO-CJ}, {@code RO-B}
 * @param postalCode  postal code (BT-38 / BT-53)
 * @param countryCode ISO 3166-1 alpha-2 country code (BT-40 / BT-55)
 */
public record Address(String street, String city, String subdivision, String postalCode, String countryCode) {
}
