package ro.einvoice.validation;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RomanianCuiTest {

    @Test
    void acceptsAValidCuiWithOrWithoutPrefix() {
        // 4267117 is a public institution's CUI, answered by ANAF's public service.
        assertThat(RomanianCui.isValid("4267117")).isTrue();
        assertThat(RomanianCui.isValid("RO4267117")).isTrue();
        assertThat(RomanianCui.isValid(" ro 4267117 ")).isTrue();
    }

    @Test
    void rejectsTyposAndJunk() {
        assertThat(RomanianCui.isValid("4267118")).isFalse();
        assertThat(RomanianCui.isValid("RO")).isFalse();
        assertThat(RomanianCui.isValid("12345678901")).isFalse();
        assertThat(RomanianCui.isValid("J40/123/2020")).isFalse();
        assertThat(RomanianCui.isValid(null)).isFalse();
    }

    @Test
    void checkDigitMatchesTheGoldenSet() {
        assertThat(RomanianCui.checkDigit("910000123")).isEqualTo(3);
        assertThat(RomanianCui.isValid("RO9100001233")).isTrue();
    }

    @Test
    void allZerosIsNotACuiEvenThoughTheCheckDigitMatches() {
        assertThat(RomanianCui.isValid("RO0000000000")).isFalse();
    }
}
