# ROC-20261230-004 — Automatic suggestions

30 December 2026, Asia/Ho_Chi_Minh. Codex on Khoi/feat/automatic-suggestions-no-stock-shelf from BE 6a858ac / FE 197b37e. Local, unreleased.

[DEC-20261230-04](../../decisions/2026-12-30/DEC-20261230-04-automatic-suggestions.md) amends DEC-20261229-01. F07/F08 no longer expose campaign switches or PUT /api/campaigns/{id}/personalisation (404). Both V47 columns are true on creation. F09 offers both sections and accepts their signed events whenever the selected layout is READY on an ACTIVE campaign, regardless of flags or industry. Q6, Q7, ranking, limits, the ELECTRONICS and OTHER level 2 exclusion and history isolation remain in force.

Discard paspm.suggestions.off. There is no switch or manual history action. Sign-out clears views. When Web Storage is blocked, guests can still browse and request suggestions with an empty viewed list. Sign-in, session recovery and logout retain their existing behaviour. Hide empty or failed sections.

F11 returns suggestionBreakdown when active, previously enabled or backed by at least one suggestion event. Otherwise omit it and show “Not available”. Keep these two lines separate from the four existing interaction totals.

Verification covers H2, MySQL and frontend regression tests. See AUTO_SUGGESTIONS_REPORT.md in the workspace for results and limitations. No schema change or backfill.
