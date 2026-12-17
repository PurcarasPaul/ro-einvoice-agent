package ro.einvoice.agent;

import com.anthropic.core.ObjectMappers;
import org.junit.jupiter.api.Test;
import ro.einvoice.TestData;
import ro.einvoice.model.Invoice;
import ro.einvoice.model.Totals;
import ro.einvoice.registry.FixtureCompanyRegistry;
import tools.jackson.core.type.TypeReference;

import java.math.BigDecimal;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static ro.einvoice.agent.ScriptedGateway.call;
import static ro.einvoice.agent.ScriptedGateway.toolCalls;

class InvoiceAgentTest {

    private final FixtureCompanyRegistry registry = FixtureCompanyRegistry.load(TestData.GOLDEN.resolve("companies.json"));
    private final Invoice good = TestData.expected("case-01");
    private final Invoice bad = good.withTotals(new Totals(new BigDecimal("1588.80"), good.totals().taxExclusive(),
            good.totals().vatAmount(), good.totals().taxInclusive(), good.totals().payable(), null));
    private final DocumentInput doc = DocumentInput.ofText("case-01.txt", "FACTURĂ ... (the text is not read by the fake model)");

    @Test
    void looksUpPartiesThenCorrectsItselfAfterAValidationError() {
        var model = new ScriptedGateway()
                .then(toolCalls(call("lookup_company", Map.of("cui", good.seller().vatId())),
                        call("lookup_company", Map.of("cui", good.buyer().vatId()))))
                .then(toolCalls(call("submit_invoice", asMap(bad))))
                .then(toolCalls(call("submit_invoice", asMap(good))));

        ExtractionResult r = new InvoiceAgent(model, registry, AgentSettings.defaults()).extract(doc);

        assertThat(r.status()).isEqualTo(ExtractionResult.Status.VALID);
        assertThat(r.submissions()).isEqualTo(2);
        assertThat(r.modelCalls()).isEqualTo(3);           // no extra turn after the valid submission
        assertThat(r.ublXml()).contains("urn:efactura.mfinante.ro:CIUS-RO:1.0.1");
        // the second lookup and the first lookup came back in ONE user message (parallel tool use)
        String secondRequest = json(model.requests.get(1));
        assertThat(secondRequest).contains("LIVADA VERDE AGRO").contains("BRUTĂRIA SPICUL DE AUR");
        // the validation error went back to the model as an is_error tool result naming the rule
        String thirdRequest = json(model.requests.get(2));
        assertThat(thirdRequest).contains("BR-CO-10").contains("\"is_error\":true").contains("Attempts left: 2");
        assertThat(r.costUsd()).isEqualTo(3 * Pricing.forModel("claude-opus-5-5").cost(new TokenUsage(1000, 200, 0, 0)));
    }

    @Test
    void stopsAfterTheRetryBudgetWithoutAnotherModelCall() {
        var model = new ScriptedGateway()
                .then(toolCalls(call("submit_invoice", asMap(bad))))
                .then(toolCalls(call("submit_invoice", asMap(bad))))
                .then(toolCalls(call("submit_invoice", asMap(bad))));

        ExtractionResult r = new InvoiceAgent(model, registry, AgentSettings.defaults()).extract(doc);

        assertThat(r.status()).isEqualTo(ExtractionResult.Status.INVALID);
        assertThat(r.submissions()).isEqualTo(3);           // first try + 2 retries
        assertThat(model.requests).hasSize(3);
        assertThat(r.report().fatal()).extracting("ruleId").contains("BR-CO-10");
    }

    @Test
    void nudgesOnceWhenTheModelForgetsToSubmit() {
        var model = new ScriptedGateway()
                .then(ScriptedGateway.text("Here is the invoice: ...", "end_turn"))
                .then(toolCalls(call("submit_invoice", asMap(good))));

        ExtractionResult r = new InvoiceAgent(model, registry, AgentSettings.defaults()).extract(doc);

        assertThat(r.status()).isEqualTo(ExtractionResult.Status.VALID);
        assertThat(json(model.requests.get(1))).contains("You have not called submit_invoice yet");
    }

    @Test
    void reportsARefusalAsAnError() {
        var model = new ScriptedGateway().then(ScriptedGateway.text("", "refusal"));
        ExtractionResult r = new InvoiceAgent(model, registry, AgentSettings.defaults()).extract(doc);
        assertThat(r.status()).isEqualTo(ExtractionResult.Status.ERROR);
        assertThat(r.error()).contains("refusal");
    }

    @Test
    void anInvalidCuiNeverReachesTheRegister() {
        var model = new ScriptedGateway()
                .then(toolCalls(call("lookup_company", Map.of("cui", "RO9100001234"))))   // wrong check digit
                .then(toolCalls(call("submit_invoice", asMap(good))));
        new InvoiceAgent(model, registry, AgentSettings.defaults()).extract(doc);
        assertThat(json(model.requests.get(1))).contains("the check digit is wrong");
    }

    @Test
    void requestsUseStrictToolsEffortAndPromptCaching() {
        var model = new ScriptedGateway().then(toolCalls(call("submit_invoice", asMap(good))));
        new InvoiceAgent(model, registry, AgentSettings.defaults()).extract(doc);
        String req = json(model.requests.getFirst());
        assertThat(req).contains("\"strict\":true").contains("\"effort\":\"low\"").contains("cache_control")
                .contains("\"model\":\"claude-opus-5-5\"");
    }

    @Test
    void submissionsSentInParallelDoNotGetPastTheRetryBudgetOrOverwriteAValidOne() {
        var five = new ScriptedGateway().then(toolCalls(call("submit_invoice", asMap(bad)), call("submit_invoice", asMap(bad)),
                call("submit_invoice", asMap(bad)), call("submit_invoice", asMap(bad)), call("submit_invoice", asMap(bad))));
        assertThat(new InvoiceAgent(five, registry, AgentSettings.defaults()).extract(doc).submissions()).isEqualTo(3);

        var validFirst = new ScriptedGateway().then(toolCalls(call("submit_invoice", asMap(good)), call("submit_invoice", asMap(bad))));
        ExtractionResult r = new InvoiceAgent(validFirst, registry, AgentSettings.defaults()).extract(doc);
        assertThat(r.status()).isEqualTo(ExtractionResult.Status.VALID);
        assertThat(r.submissions()).isEqualTo(1);
    }

    @Test
    void stopsAtTheTurnCap() {
        var model = new ScriptedGateway();
        for (int i = 0; i < 9; i++) {
            model.then(toolCalls(call("lookup_company", Map.of("cui", good.seller().vatId()))));
        }
        ExtractionResult r = new InvoiceAgent(model, registry, AgentSettings.defaults()).extract(doc);
        assertThat(model.requests).hasSize(8);
        assertThat(r.status()).isEqualTo(ExtractionResult.Status.NO_SUBMISSION);
    }

    static Map<String, Object> asMap(Invoice inv) {
        return TestData.JSON.readValue(TestData.JSON.writeValueAsString(inv), new TypeReference<Map<String, Object>>() {
        });
    }

    static String json(com.anthropic.models.messages.MessageCreateParams p) {
        try {
            return ObjectMappers.jsonMapper().writeValueAsString(p._body());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
