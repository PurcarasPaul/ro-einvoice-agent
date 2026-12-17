# ro-einvoice-agent

**A Claude agent and MCP server for Romania's mandatory e-Factura.** It turns a supplier invoice (PDF or text,
any layout, Romanian or English) into CIUS-RO UBL 2.1 XML that passes validation. It looks the companies up in
ANAF's public register and fixes its own mistakes when the validator objects. CI runs the 25-invoice eval on the
offline regex baseline; the Claude agent itself has not been scored yet.

Java 21 · Spring Boot 4.1 · Spring AI 2.1 (MCP server) · Anthropic Java SDK (agent loop) · PDFBox · JUnit 5

![demo](docs/demo.gif)

> The GIF shows real output: the local validator and ANAF's official validator flag the same three errors on a
> broken invoice, a live ANAF register lookup, and the offline baseline eval.

## What it shows, in 30 seconds

| Skill | Where |
|---|---|
| **LLM API with tool calling** | [`InvoiceAgent`](src/main/java/ro/einvoice/agent/InvoiceAgent.java): a hand-written tool-use loop on the Messages API with strict tool schemas, parallel tool calls, prompt caching, effort control, refusal and `max_tokens` handling, and token and cost accounting per call |
| **Agent that verifies itself** | Validation errors go back to Claude as `is_error` tool results that name the rule ("BR-CO-10: sum of lines is 3708.00 but the invoice states 3808.00"). The agent re-reads the document and resubmits, at most 2 retries. The loop stops on the first valid submission, without paying for one more model turn |
| **MCP server** | [`EInvoiceMcpTools`](src/main/java/ro/einvoice/mcp/EInvoiceMcpTools.java): `company_lookup`, `validate_invoice`, `extract_invoice` over stdio, for Claude Desktop, Claude Code or any MCP client |
| **Evals in CI** | 25 synthetic invoices in 7 layouts, field-level precision and recall, validation pass rate, cost and latency per invoice. Today CI scores only the offline regex baseline, with a threshold gate that fails the build on a regression. Claude runs can be recorded and replayed without a key, but **none is recorded yet** |
| **Domain depth** | 48 EN 16931 / CIUS-RO rules, checked against **ANAF's official validator**, which accepts 21 of 25 golden invoices. The rest are explained [below](#what-anafs-validator-taught-the-local-one) |

## Architecture

```mermaid
flowchart LR
  CD["Claude Desktop / Claude Code"] -- "MCP (stdio)" --> MCP["Spring AI MCP server<br/>company_lookup · validate_invoice · extract_invoice"]
  CLI["CLI / CI"] --> AG
  MCP --> AG["InvoiceAgent<br/>manual tool-use loop"]
  AG -- "Messages API<br/>strict tools · caching" --> GW{"ClaudeGateway"}
  GW --> API["Claude API"]
  GW --> CAS[("cassettes<br/>record / replay")]
  AG -- "lookup_company" --> REG["CompanyRegistry"]
  REG --> ANAF["ANAF VAT register v9<br/>(1 req/s, cached)"]
  REG --> FIX[("synthetic fixtures")]
  AG -- "submit_invoice" --> UBL["UBL 2.1 writer"] --> VAL["CIUS-RO validator<br/>48 rules"]
  VAL -- "errors as tool_result" --> AG
  VAL -. "cross-checked" .-> OFF["ANAF official validator"]
  EV["Eval harness<br/>25 golden invoices"] --> AG
  EV --> REP["report.md / report.json<br/>threshold gate"]
```

```mermaid
sequenceDiagram
  participant A as InvoiceAgent
  participant C as Claude
  participant R as ANAF register
  participant V as UBL writer + validator
  A->>C: system prompt + invoice text, tools
  C->>A: lookup_company(seller) + lookup_company(buyer)  [parallel]
  A->>R: 2 lookups (rate-limited, cached)
  A->>C: both results in one user message
  C->>A: submit_invoice({...})
  A->>V: write UBL, validate
  V-->>A: BR-CO-10 sum of lines 3708.00 ≠ 3808.00
  A->>C: tool_result is_error: the rule, the numbers, "attempts left: 2"
  C->>A: submit_invoice({... corrected})
  A->>V: valid ✓ (stop here, no extra turn)
```

## Eval results

The golden set is 25 synthetic invoices from 12 fictional Romanian companies and 3 fictional EU companies. It covers
**6 clean layouts** (Romanian, English, bilingual, markdown table, e-mail body, two-line receipt), **3 PDFs** and
**6 OCR-like scans**. Scans have letter swaps in labels, a trade name instead of the registered one, a bare CUI
plus "Atribut fiscal: RO", wrapped descriptions, shuffled columns, "1 234,56" amounts and "30 zile de la emitere"
due dates. Tax coverage: 21% / 11% VAT, mixed rates, domestic reverse charge (wood, cereals), intra-EU supplies
in EUR with VAT in RON, sellers that are not VAT-registered, and Bucharest sectors.

| Extractor | Field F1 | Precision | Recall | Valid UBL | Cost / invoice | p50 latency |
|---|---|---|---|---|---|---|
| Heuristic baseline (regex, no LLM) | 83.8% | 90.8% | 77.8% | 12 / 25 | $0 | 5 ms |
| Claude Opus 5.5 (effort low) | *pending first recorded run* | | | | *est. ~$0.12* | |
| Claude Haiku 5.5 (effort low) | *pending first recorded run* | | | | *est. ~$0.003* | |

The baseline is strong on clean templates and falls apart on scans (46.6% F1) and on mixed rates (67.4%). That
gap is what the agent is for. Full report: [`eval/reports/baseline/report.md`](eval/reports/baseline/report.md),
with breakdowns by field group, by invoice kind and by most frequent field error. The Claude rows are empty because
no run has been recorded, so how well the agent does on this set is not known yet.
[`scripts/record-evals.ps1`](scripts/record-evals.ps1) records both models with a budget cap (about $3 in total),
and from then on CI replays them for free.

**How it is scored** ([`FieldScorer`](src/main/java/ro/einvoice/eval/FieldScorer.java)): every invoice is
flattened to about 50 fields (`lines[3].netAmount`, `seller.address.subdivision`, `vat[S 21].taxAmount`, ...).
Precision is correct over predicted fields, so an invented value hurts it. Recall is correct over expected
fields, so a missed value hurts it. Amounts compare as numbers. Text is compared after NFC normalisation, ignoring
case, and with **ş/ţ (cedilla) equal to ș/ț (comma-below)**, the classic Romanian encoding trap. Company names
ignore dots ("S.R.L." = "SRL"). Street and item names accept OCR-level edit distance.

## Quickstart (≤ 10 minutes)

Needs Java 21. Maven comes with the wrapper.

```bash
git clone <this repo> && cd ro-einvoice-agent
./mvnw package                     # builds, runs the tests and the baseline eval gate (no key needed)

./einvoice validate samples/broken-invoice.xml            # local CIUS-RO rules, plain-word errors
./einvoice validate samples/broken-invoice.xml --official # + ANAF's official validator (public, 1 request)
./einvoice lookup RO4267117                               # ANAF register, live
./einvoice eval --mode baseline                           # offline eval, writes eval/reports/baseline/
```

With your own key (the code only reads it from the environment):

```bash
export ANTHROPIC_API_KEY=...       # PowerShell: $env:ANTHROPIC_API_KEY = "..."
./einvoice extract samples/invoice-bilingual.pdf --fixtures eval/golden/companies.json --out invoice.xml
./einvoice eval --mode record --model claude-haiku-5-5 --budget-usd 0.50   # record a run for CI
```

(`--fixtures` is there because the sample companies are fictional; without it the agent uses the live ANAF register.)
On Windows use `einvoice.cmd` or `java -jar target/ro-einvoice-agent.jar`.

## Use it from Claude Desktop or Claude Code

**Claude Code:** the repo ships a [`.mcp.json`](.mcp.json). Build the jar and open Claude Code in the folder, or
add the server globally:

```bash
claude mcp add ro-einvoice -- java -jar /absolute/path/to/target/ro-einvoice-agent.jar mcp
```

**Claude Desktop:** add this to `claude_desktop_config.json` (Settings → Developer → Edit Config):

```json
{
  "mcpServers": {
    "ro-einvoice": {
      "command": "java",
      "args": ["-jar", "/absolute/path/to/target/ro-einvoice-agent.jar", "mcp"],
      "env": { "ANTHROPIC_API_KEY": "only needed for extract_invoice" }
    }
  }
}
```

Then ask: *"Is RO4267117 registered for e-Factura?"*, *"Validate this XML"*, or *"Convert
C:\invoices\supplier.pdf to e-Factura XML and save it next to it."* [`scripts/mcp_smoke.py`](scripts/mcp_smoke.py)
does the same over stdio. It initializes, lists the 3 tools, validates a good and a broken invoice, and runs a live
lookup.

## Design choices

**Why MCP.** e-Factura work happens wherever the accountant or developer already is: in a chat, an IDE or a
script. MCP exposes the same three capabilities to every client without writing one integration per client. The
tools are deliberately coarse: `extract_invoice` is a whole agent behind one tool call, so the host model gets a
validated result back instead of having to drive 48 rules itself.

**Why the official Anthropic SDK for the loop, and Spring AI for MCP.** Spring AI's MCP server starter is the
idiomatic way to serve MCP from Spring Boot, so it is used there. The agent loop needs things a portable chat
abstraction hides: strict tool schemas, effort, prompt caching breakpoints, exact usage including cache tokens
(for cost), stop reasons such as `refusal`, and an exact request body to hash for record/replay. So it talks to
the Messages API through the official SDK, behind a one-method [`ClaudeGateway`](src/main/java/ro/einvoice/agent/ClaudeGateway.java).

**Why a hand-written loop instead of the SDK's tool runner.** The loop stops as soon as a submission is valid. A
generic runner would send the tool result back and pay for one more turn in which the model only says "done". It
also counts retries separately from model turns, enforces a turn cap, and nudges once if the model answers in
prose instead of calling `submit_invoice`. Each of these paths has a test with a scripted fake model
([`InvoiceAgentTest`](src/test/java/ro/einvoice/agent/InvoiceAgentTest.java)).

**The validator is the ground truth, not the model.** The model never writes XML. It fills a strict JSON schema
that mirrors the `Invoice` record, and deterministic Java writes and validates the UBL. Errors are written for
the model to act on: the rule id, the field (BT-xx), and the expected and actual numbers. A CUI with a bad check
digit is rejected before any network call, so an OCR slip never reaches ANAF.

**How the evals guard against regressions.** Cassettes are keyed by the SHA-256 of the *whole* canonical request:
model, system prompt, tool schemas and every message so far. If you change one word of the prompt, the schema or
a validator message, replay misses and the build fails until you re-record and re-score. A stale recording can
never pass for code it was not recorded with. [`EvalGateTest`](src/test/java/ro/einvoice/eval/EvalGateTest.java)
will hold every recorded run to the F1 and valid-count floors in [`eval/thresholds.json`](eval/thresholds.json). The
offline baseline, which runs today, guards the deterministic parts: writer, validator and scorer.

**Cost per invoice.** Every call's usage is priced at list price ([`Pricing`](src/main/java/ro/einvoice/agent/Pricing.java))
and summed per invoice: input, output, cache writes and cache reads. Estimated before the first live run: about
3 model calls and 12k input / 3.5k output tokens per invoice, so ~$0.12 on Opus 5.5 at low effort and ~$0.003
on Haiku 5.5. The report will show the measured figure. Live runs take `--budget-usd` and
start no new invoice once it is spent, so the last one can go slightly over.

## What ANAF's validator taught the local one

The first version of the golden set passed every local rule. Then all 25 XMLs went to ANAF's public validator
(`webservicesp.anaf.ro/prod/FCTEL/rest/validare/FACT1`, one request every 2 s), and **11 were rejected**. Each
rejection became a local rule and a code fix:

| ANAF said | Fix |
|---|---|
| BR-CO-25: an amount is due but there is no due date | new local rule, and due dates in the data model |
| BR-IC-11 / BR-IC-12: an intra-EU supply needs a delivery date and a deliver-to country | `Invoice.Delivery`, two new rules, a prompt instruction |
| BR-RO-180 / 200 / 210: a delivery address needs a street, a city and a region | the writer fills the delivery address from the buyer, plus a new rule |
| BR-O-02: a seller that is not VAT-registered may not show the buyer's VAT id | new rule; the buyer is identified by CUI instead |

Now 21 of 25 are accepted ([`eval/official-validation.json`](eval/official-validation.json)). The 4 that are not
fail one check, `ERRIdentif` ("buyer CUI not identified"), and all 4 have a *fictional* EU buyer. ANAF's
service looks foreign buyers up outside the Schematron. Real VAT ids are never used here, so this one stays
open. Every Schematron rule passes. The rule catalogue is in [`docs/RULES.md`](docs/RULES.md), generated from code.

## Project layout

```
src/main/java/ro/einvoice/
  agent/       InvoiceAgent (the loop), AgentTools (strict schemas), ClaudeGateway (+ live, cassette), Pricing
  validation/  CiusRoValidator (48 rules), RomanianCui (check digit), AnafOfficialValidator
  registry/    CompanyRegistry (sealed): AnafCompanyRegistry (v9, rate-limited), FixtureCompanyRegistry
  ubl/         UblWriter / UblReader (UBL 2.1, XXE-safe)
  model/       Invoice, Party, InvoiceLine, VatSubtotal, Totals (records)
  eval/        GoldenSetGenerator, EvalRunner, FieldScorer, EvalSummary, EvalReportWriter
  baseline/    HeuristicExtractor (regex + arithmetic, no LLM)
  mcp/         EInvoiceMcpTools (@McpTool), EInvoiceProperties
  cli/         Cli (plain Java, fast start)
eval/golden/   25 cases (input + expected.json), companies.json, manifest.json
eval/reports/  report.md + report.json per extractor
eval/cassettes/ recorded Claude runs, replayed by CI (not in the repo yet: none recorded)
```

## Data, terms and limits

- **Synthetic data only.** Every company is invented. The Romanian CUIs are 10-digit numbers with a valid check
  digit, far above the range ANAF has assigned, and ANAF confirmed all 12 are absent. EU VAT ids use 999 test
  prefixes. No real invoice or personal data is in the repo.
- **ANAF services** are free public endpoints. The clients send at most 1 request per second (the documented
  limit), and register answers are cached. This repo only sends its own synthetic invoices to the official validator;
  `--official` and the MCP tool's `official` flag send whatever invoice you give them.
- **Scope:** invoices (type 380/384/389/751) without document-level allowances, charges or prepayments; no credit
  notes; no upload to SPV (that needs OAuth with a qualified certificate and is out of scope). The local
  validator is a documented subset, and it reports invoices with allowances, prepayments or a price base quantity as
  failing even when they are correct. For production, ANAF's own validator remains the authority.
- **Untrusted input.** Invoice text goes to the model as is, so a document can try to instruct it. The agent has two
  tools, a register lookup and `submit_invoice`; it cannot read files, send anything or file an invoice, so the worst
  case is wrong data. The validator checks arithmetic and format, not whether the values match the document: review the
  result before filing it. There is no adversarial eval yet.
- Not tax advice.

## License

MIT, see [LICENSE](LICENSE).
