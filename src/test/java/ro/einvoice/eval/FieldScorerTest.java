package ro.einvoice.eval;

import org.junit.jupiter.api.Test;
import ro.einvoice.TestData;
import ro.einvoice.model.Invoice;
import ro.einvoice.model.InvoiceLine;
import ro.einvoice.model.Party;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FieldScorerTest {

    private final FieldScorer scorer = new FieldScorer();
    private final Invoice gold = TestData.expected("case-01");

    @Test
    void identicalInvoicesScorePerfect() {
        var s = scorer.score(gold, gold);
        assertThat(s.mismatches()).isEmpty();
        assertThat(s.total().f1()).isEqualTo(1.0);
    }

    @Test
    void cedillaAndCaseAndCompanySuffixPunctuationAreNotErrors() {
        Party b = gold.buyer();
        Invoice variant = gold.withBuyer(new Party("BRUTĂRIA SPICUL DE AUR SRL", b.vatId(), b.companyId(), b.address()));
        assertThat(scorer.score(gold, variant).mismatches()).isEmpty();
        assertThat(FieldScorer.norm("Țesătoria")).isEqualTo(FieldScorer.norm("Ţesătoria"));   // ț vs ţ
    }

    @Test
    void aMissedFieldHurtsRecallAndAnInventedOneHurtsPrecision() {
        Invoice missing = gold.withDueDate(null);
        var s1 = scorer.score(gold, missing).total();
        assertThat(s1.recall()).isLessThan(1.0);
        assertThat(s1.precision()).isEqualTo(1.0);

        List<InvoiceLine> lines = new ArrayList<>(gold.lines());
        lines.add(new InvoiceLine("Invented", BigDecimal.ONE, "H87", BigDecimal.TEN, BigDecimal.TEN, gold.lines().getFirst().vatCategory(), BigDecimal.TEN));
        var s2 = scorer.score(gold, gold.withLines(lines)).total();
        assertThat(s2.precision()).isLessThan(1.0);
        assertThat(s2.recall()).isEqualTo(1.0);
    }

    @Test
    void amountsCompareAsNumbers() {
        assertThat(FieldScorer.same(new BigDecimal("1558.8"), new BigDecimal("1558.80"), FieldScorer.Kind.NUMBER)).isTrue();
    }
}
