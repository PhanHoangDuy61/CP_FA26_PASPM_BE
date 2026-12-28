# ROC-20261228-021 — Clearer explanations after the independent review

| Field | Value |
|---|---|
| Date | 2026-12-28, Asia/Ho_Chi_Minh |
| Agent | Claude |
| Type | Fix, tests and documentation |
| Features | F02, F03, F06 |
| Branch and base | Khoi/feat/ext-v2-explanation-fixes from the local dev_v2 |
| Release | Local only, unreleased. Ship backend and frontend together |
| Index | [Daily record](README.md) |

## 1. Request and scope

Fix the findings M1–M3 and m2–m3 of the independent review ([DEC-20261228-19](../../decisions/2026-12-28/DEC-20261228-19-explanations-at-read-time.md)).

## 2. Changes

- `RecommendationExplanation` words the sentences at read time. `RecommendationAnalysis` keeps only the label and the metrics.
- `RecAnalysis` adds `warning` and `products`.
- `GET /api/products` adds `includePriority` and two sort fields.

## 3. Effect on existing data and clients

- No migration, rule, label or threshold changes. Stored recommendations and metrics are unchanged; only the text shown is new.
- All response fields are additive.

## 4. Tests

New: `RecommendationExplanationTest`, `RecommendationExplanationIntegrationTest`, one Product list case in `UtilityIntegrationTest`. `RecommendationAnalysisTest` keeps its label and metric checks; its sentence checks moved to the new tests. The results of the full run are in the extension report of the owner, not here.
