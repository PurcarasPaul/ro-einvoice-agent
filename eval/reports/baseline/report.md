# Eval report: heuristic-baseline (no LLM)

Mode: **baseline** · cases: 25 · finished 2026-11-21T21:06:12.006204200Z

| Metric | Value |
|---|---|
| Field precision | 90.8% |
| Field recall | 77.8% |
| Field F1 | 83.8% |
| Invoices with every field right | 5 / 25 |
| Valid CIUS-RO UBL (local validator) | 12 / 25 (48.0%) |
| Valid at the first submission | 12 / 25 |
| Fixed by the self-correction loop | 0 |
| Model calls per invoice (mean) | 0.00 |
| Cost per invoice (list price) | $0.0000 |
| Total cost | $0.0000 |
| Latency p50 / p95 | 4 ms / 22 ms |
| Tokens in / out / cache read | 0 / 0 / 0 |

## By field group

| Group | Precision | Recall | F1 | Fields |
|---|---|---|---|---|
| header | 98.4% | 87.1% | 92.4% | 139 |
| parties | 98.4% | 96.1% | 97.3% | 388 |
| lines | 88.6% | 64.6% | 74.7% | 517 |
| vat | 83.3% | 68.2% | 75.0% | 66 |
| totals | 71.0% | 71.0% | 71.0% | 131 |

## By invoice kind (F1)

| Tag | F1 |
|---|---|
| bilingual | 98.3% |
| bucharest | 89.7% |
| email | 81.5% |
| en | 97.7% |
| eu-buyer | 96.6% |
| foreign-currency | 97.7% |
| multi-rate | 67.4% |
| non-vat-seller | 93.5% |
| pdf | 98.7% |
| pipes | 83.3% |
| receipt | 98.4% |
| ro | 94.8% |
| scan | 46.6% |
| vat-ae | 83.8% |
| vat-k | 96.6% |
| vat-o | 93.5% |
| vat-s | 78.8% |

## Cases

| Case | Tags | Status | Tries | F1 | Cost | Latency | First mismatches |
|---|---|---|---|---|---|---|---|
| case-01 | ro, vat-s | VALID | 1 | 96.4% | $0.0000 | 177 ms | `lines[1].unitCode`, `lines[2].unitCode` |
| case-02 | scan, vat-s | INVALID | 1 | 47.7% | $0.0000 | 12 ms | `number`, `issueDate`, `dueDate` |
| case-03 | bilingual, pdf, vat-s, bucharest | VALID | 1 | 100.0% | $0.0000 | 11 ms |  |
| case-04 | en, foreign-currency, vat-k, eu-buyer | INVALID | 1 | 96.6% | $0.0000 | 22 ms | `buyer.address.city`, `buyer.address.subdivision`, `buyer.address.postalCode` |
| case-05 | scan, multi-rate, vat-s | INVALID | 1 | 43.0% | $0.0000 | 4 ms | `number`, `issueDate`, `dueDate` |
| case-06 | email, vat-o, non-vat-seller | INVALID | 1 | 96.7% | $0.0000 | 6 ms | `buyer.vatId`, `buyer.companyId` |
| case-07 | ro, vat-ae | VALID | 1 | 95.3% | $0.0000 | 6 ms | `lines[1].unitCode`, `lines[2].unitCode` |
| case-08 | receipt, foreign-currency, vat-k, eu-buyer | INVALID | 1 | 96.6% | $0.0000 | 5 ms | `buyer.address.city`, `buyer.address.subdivision`, `buyer.address.postalCode` |
| case-09 | en, foreign-currency, vat-k, bucharest, eu-buyer | INVALID | 1 | 96.6% | $0.0000 | 5 ms | `buyer.address.city`, `buyer.address.subdivision`, `buyer.address.postalCode` |
| case-10 | bilingual, multi-rate, vat-ae, vat-s | VALID | 1 | 100.0% | $0.0000 | 5 ms |  |
| case-11 | ro, pdf, vat-s | VALID | 1 | 96.4% | $0.0000 | 7 ms | `lines[3].unitCode`, `lines[4].unitCode` |
| case-12 | pipes, vat-o, non-vat-seller | INVALID | 1 | 93.7% | $0.0000 | 3 ms | `buyer.vatId`, `buyer.companyId`, `lines[1].unitCode` |
| case-13 | bilingual, foreign-currency, vat-s, bucharest | VALID | 1 | 100.0% | $0.0000 | 4 ms |  |
| case-14 | email, vat-s, bucharest | VALID | 1 | 98.0% | $0.0000 | 4 ms | `lines[2].description` |
| case-15 | scan, vat-s | INVALID | 1 | 41.9% | $0.0000 | 2 ms | `number`, `issueDate`, `dueDate` |
| case-16 | scan, vat-s | INVALID | 1 | 45.6% | $0.0000 | 2 ms | `number`, `issueDate`, `dueDate` |
| case-17 | pipes, vat-s, bucharest | VALID | 1 | 74.2% | $0.0000 | 4 ms | `lines[1].unitCode`, `lines[1].vatCategory`, `lines[1].vatRate` |
| case-18 | bilingual, foreign-currency, vat-k, eu-buyer | INVALID | 1 | 96.6% | $0.0000 | 3 ms | `buyer.address.city`, `buyer.address.subdivision`, `buyer.address.postalCode` |
| case-19 | email, vat-s, bucharest | VALID | 1 | 52.4% | $0.0000 | 4 ms | `lines[1].description`, `lines[1].quantity`, `lines[1].unitCode` |
| case-20 | scan, vat-s | INVALID | 1 | 55.4% | $0.0000 | 2 ms | `number`, `issueDate`, `dueDate` |
| case-21 | en, pdf, foreign-currency, vat-s | VALID | 1 | 100.0% | $0.0000 | 3 ms |  |
| case-22 | scan, multi-rate, vat-ae, vat-s | INVALID | 1 | 48.0% | $0.0000 | 2 ms | `number`, `issueDate`, `dueDate` |
| case-23 | ro, vat-o, non-vat-seller | INVALID | 1 | 90.1% | $0.0000 | 3 ms | `buyer.vatId`, `buyer.companyId`, `lines[1].unitCode` |
| case-24 | receipt, vat-s, bucharest | VALID | 1 | 100.0% | $0.0000 | 3 ms |  |
| case-25 | bilingual, vat-s, bucharest | VALID | 1 | 95.2% | $0.0000 | 3 ms | `lines[2].description`, `lines[3].description`, `lines[4].description` |

## Most frequent field errors

| Field | Errors |
|---|---|
| `lines[*].unitCode` | 36 |
| `lines[*].description` | 30 |
| `lines[*].netAmount` | 26 |
| `lines[*].quantity` | 26 |
| `lines[*].unitPrice` | 26 |
| `lines[*].vatCategory` | 23 |
| `lines[*].vatRate` | 23 |
| `vat[*].taxAmount` | 11 |
| `vat[*].taxableAmount` | 11 |
| `totals.payable` | 8 |
| `totals.taxInclusive` | 8 |
| `totals.vatAmount` | 8 |

Scoring: see `FieldScorer` (precision = correct / predicted fields, recall = correct / expected fields; amounts compared as numbers, text normalised). Costs are list prices from `Pricing`.
