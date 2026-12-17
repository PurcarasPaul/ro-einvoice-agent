package ro.einvoice.cli;

import org.junit.jupiter.api.Test;
import ro.einvoice.validation.AnafOfficialValidator;

import static org.assertj.core.api.Assertions.assertThat;

class CliTest {

    @Test
    void anAnafOutageIsNotReportedAsAnInvalidInvoice() {
        var outage = AnafOfficialValidator.parse(500, "{\"error\":\"Internal Server Error\"}");
        assertThat(Cli.verdict(outage)).isEqualTo("NOT CHECKED");
        assertThat(Cli.validateExitCode(true, outage)).isEqualTo(1);
    }

    @Test
    void anafRejectingTheInvoiceFailsTheCommand() {
        var nok = AnafOfficialValidator.parse(200, "{\"stare\":\"nok\",\"Messages\":[{\"message\":\"codEroare=BR-S-08; x\"}]}");
        assertThat(Cli.verdict(nok)).isEqualTo("INVALID");
        assertThat(Cli.validateExitCode(true, nok)).isEqualTo(1);
        assertThat(Cli.validateExitCode(true, null)).isZero();
    }
}
