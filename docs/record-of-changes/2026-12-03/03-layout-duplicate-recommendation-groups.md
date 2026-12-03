# ROC-20261203-003 — Layout B duplicate recommendation groups

| Field | Value |
|---|---|
| Date / timezone | 2026-12-03 / Asia/Ho_Chi_Minh |
| Type | UAT correction |
| Features | F07, F08, F09 and F05 error copy |
| Branch / base HEAD | `Khoi/feat/layout-product-reuse` / `71ca30a` |
| Release status | UNRELEASED |

## Changes

- Layout B now compares complete BUNDLE, FBT and CROSS_SELL groups on saved membership. The existing validation checked in-block Product uniqueness and capacity but had no check for equivalent complete blocks.
- DRAFT saves return a validation error naming both conflicting blocks. Initial campaign recommendation insertion and readiness or lifecycle checks reject a duplicate. Historic rollback validates the selected layout before transitioning either campaign.
- Placement and option DTOs expose the nullable F06 CROSS_SELL source anchor. The public storefront retains its block anchor consensus behavior. Frozen revision JSON, replay report assumptions and migrations remain unchanged.
- The whole-unit integer capacity error now describes the rounding unit as “1 VND”. Numeric conversion and limits are unchanged. See [DEC-20261203-03](../../decisions/2026-12-03/DEC-20261203-03-layout-duplicate-recommendation-groups.md) and the [API contract](../../api/F07_F08_LAYOUT_CAMPAIGN_API.md).

## Verification

| Environment | Command or method | Result |
|---|---|---|
| Java 17, disposable H2 | New duplicate bundle, FBT and cross-sell regressions against the prior implementation | 3 expected failures |
| Java 17, disposable H2 | `./mvnw -o -B -Dtest=LayoutCampaignIntegrationTest,LayoutRulesTest,StorefrontIntegrationTest,MiningWholeUnitFallbackTest test` | 56 passed, 0 failures, 0 errors, 0 skipped |
| Java 17, disposable H2 | `TransactionExcelImportIntegrationTest#openApiDocumentsBothMultipartImportRoutes` with `-Dpaspm.test.export-openapi=true` | Passed. The checked-in OpenAPI format retains only the two added response properties. |

The Phase 1 UAT correction also shares the Homepage and Store Bundle card, adds the Homepage versioned Cart action, and uses English for application-owned UI labels. Merchant-managed text and VND display are preserved. Store Admin sees the saved placement and distinct-product counts in the offline report for its frozen layout revision.

The MySQL, hosted CI, browser and PO acceptance evidence is tracked with Phase 1 verification.
