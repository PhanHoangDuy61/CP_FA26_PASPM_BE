# ROC-20270101-002 — `dev` in the extension line, combo price and notifications

Unreleased, on `Khoi/merge/dev-into-dev-v2`. See DEC-20270101-02.

- Merged `dev` 38826eb with a merge commit: pagination bounds, field errors, retail display fields and wording. Conflicts were in documents only; both sides are kept in date order.
- The running API described `page` and `pageSize` of the order and reconciliation lists as text; it now says integer with a default, like `openapi.json`. No rule, endpoint or migration change.
- Frontend: merged `dev` eda431d (notification centre). The bell follows EN | VI on customer pages. An order opened from a notification no longer hides the payment of the next order. Combo prices equal the cart. At checkout the client reads both answers for single fields: the map of the pickup contact and the `VALIDATION_ERROR` list.

Evidence: full backend suite on H2, MySQL 8.4, SPMF and several JVMs: 1,508 tests, 0 failures, 7 skipped (they need properties that are off by default). Frontend numbers are in `outputs/extension_20261228/DEV_SYNC_REPORT.md` of the workspace. CI: NOT RUN (nothing was pushed).
