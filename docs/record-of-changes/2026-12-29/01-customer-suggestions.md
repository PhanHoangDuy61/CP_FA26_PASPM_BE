# ROC-20261229-001 — Customer suggestions

| Field | Value |
|---|---|
| Date | 29 December 2026, Asia/Ho_Chi_Minh |
| Agent | Codex |
| Type | Implementation, migration, tests and API documentation |
| Features | F02, F06 consumption, F07/F08, F09, F10, F11 and F12 history |
| Branch | Khoi/feat/ext-p3-personalisation |
| Base | Backend fb2cc8a, frontend 135f4ca on dev_v2 |
| Release | Local commits only |
| Daily summary | [29 December](README.md) |

## Scope and implementation

Follow [DEC-20261229-01](../../decisions/2026-12-29/DEC-20261229-01-customer-suggestions.md). Add Store-scoped category conflict detection, fictional grocery data, versioned draft preferences, an optional guest or customer API, signed section events and separate analytics. The frontend owns tab-local views, account expiry, opt-out, section placement, merchant controls and reporting. No new mining, scoring, approval or label logic.

| Path | Change |
|---|---|
| [Category service](../../../src/main/java/vn/edu/fpt/paspm/catalog/category/CategoryService.java) | Lock the Store and check names under READ_COMMITTED to include the previous writer |
| [Seed](../../../scripts/seed/team_demo_grocery.sql) | Create fictional stock and recent sales once with explicit confirmation |
| [V47](../../../src/main/java/db/migration/V47__campaign_personalisation.java) | Add two disabled defaults and extend event checks without relaxing existing branches |
| [Layout](../../../src/main/java/vn/edu/fpt/paspm/layout/) | Protect settings with role, DRAFT and version checks |
| [Storefront](../../../src/main/java/vn/edu/fpt/paspm/storefront/) | Read public items, current availability, approved sources and authenticated order history. Bind signed interactions to the selected product |
| [Dashboard](../../../src/main/java/vn/edu/fpt/paspm/dashboard/) | Keep suggestion counts out of the four existing types |
| [Tests](../../../src/test/java/vn/edu/fpt/paspm/) | Cover migrations, conflicting writes, seed safety, provenance, ranking, evidence, history, settings and interactions |
| [API changes](../../api/API_CHANGELOG.md) | Update feature contracts and OpenAPI |

## Compatibility and verification

Existing campaigns stay off. The disabled public home response omits the optional field. F02 creates and renames may now return 409 CATEGORY_NAME_DUPLICATE. V47 retains existing event rows on populated V46 upgrades. A test fixture includes both new false defaults in its exact comparison. Test-only MySQL direct writes map constraint error 3819 to the existing Spring assertion type.

The FoodMart comparison used two fresh databases with 365 days, 25 December 2026 as the analysis date, 1–3 October and PERCENTAGE 0.12. Both revisions produced 18,679,730.54 total weighted utility, 358 patterns and 30 BUNDLE, 41 CROSS_SELL, 16 FBT and 20 BANNER recommendations. All 500 weights and 107 labels matched. The separate 30-day run also matched across revisions.

## Limitations and delivery

Browser checks use simulated Google sign-in and synthetic payments. Shared open tabs and observed event timestamps have privacy limits described in the decision. The workspace Phase 3 report contains the run matrix, including browser failures reproduced on the base revision, opt-in coverage and the interrupted MySQL run. No production deployment or remote publication.

## Review amendments

Q6 keeps viewed purchases eligible for Buy again. Restrict suggestion requests to 120 per IP per minute separately from interactions. Require JSON booleans for the draft switches. The frontend clears guest history across tabs, preserves suggestions during cart refresh and shows both preferences on published and other non-draft campaigns.
