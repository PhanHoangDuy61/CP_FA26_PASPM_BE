# ROC-20261203-004 — Campaign rejection and feedback history

| Field | Value |
|---|---|
| Date / timezone | 2026-12-03 / Asia/Ho_Chi_Minh |
| Type | Phase 2A feature |
| Feature | F08 |
| Branch / base HEAD | `Khoi/feat/campaign-reject-feedback` / `5a3151d` |
| Release status | UNRELEASED |

## Changes

- Add the Store Admin rejection operation for PUBLISHED campaigns. Reject validates the version and trimmed feedback, then returns the campaign to DRAFT and clears its decision, selection and decision report.
- Append the rejection in the campaign transaction using versioned JSON in the existing `campaign_history` row. Keep the rejected version, selected frozen layout revision, actor ID and role, feedback, statuses and time. A rejection leaves other campaigns untouched.
- Add the same-Store staff rejection history read, newest first. Earlier rejections remain available after the Merchandiser corrects and republishes the campaign, including after activation and rollback.
- Record the product decision and update the API contract, OpenAPI, RBAC, frontend handoff and product documents. This change reuses the V23 schema. [DEC-20261203-04](../../decisions/2026-12-03/DEC-20261203-04-campaign-reject-feedback.md) · [API contract](../../api/F07_F08_LAYOUT_CAMPAIGN_API.md#campaign-rejection-and-feedback-history)

## Verification

| Environment | Command or method | Result |
|---|---|---|
| Java 17, disposable H2 | Single rejection regression run before implementation | Expected 404 where the test requires 200 |
| Java 17, disposable H2 | `./mvnw -o -B test -Dtest='LayoutCampaignIntegrationTest,LayoutRulesTest,StorefrontIntegrationTest,TransactionExcelImportIntegrationTest#openApiDocumentsBothMultipartImportRoutes' -Dpaspm.test.export-openapi=true` | 55 passed, 0 failures, 0 errors, 0 skipped. Only the new paths and schemas from the runtime export were applied. |

The MySQL, live Backend/Frontend, hosted CI and manual Product Owner acceptance results belong to the Phase 2 verification record.
