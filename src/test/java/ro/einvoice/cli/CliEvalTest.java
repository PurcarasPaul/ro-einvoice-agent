package ro.einvoice.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class CliEvalTest {

    @Test
    void anEvalWhereCasesErrorExitsNonZero(@TempDir Path out) throws Exception {
        // no cassettes for this model: every case is a replay miss
        int exit = Cli.run(new String[]{"eval", "--mode", "replay", "--model", "never-recorded", "--out", out.toString()});
        assertThat(exit).isEqualTo(1);
        assertThat(out.resolve("report.md")).exists();
    }
}
