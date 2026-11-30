# ROC-20261201-001: Checkout list SQL separators

The checkout order and reconciliation list queries lost SQL whitespace at Java text-block boundaries. Explicit separators repair the queries without changing response shapes, authorization, stored data or migrations. Regression coverage includes the five list calls and Store isolation. Additional runtime verification is reported in the PR evidence; do not assume an unexecuted check passed.

Open contract questions remain unchanged: the API document describes Page while the implementation returns an array; customer and pickup fields and QR payload are absent; three error codes appear only in code; PaymentView without a payment attempt is undefined; status enums are represented as strings; polling guidance is absent. Product Owner and API owners must decide the intended contract separately.

The black-box generator snapshot was run with F12 cases TC-F12-001–005 and trace check `missing: []`. Its F07–F09 output includes unmerged changes, so only the generated F12 cases were reconciled into the dev pack to preserve dev content; the complete pack was not regenerated from a source matching dev. Regenerate it again after backend PRs #62 and #63 are integrated, so their cases and traceability are retained.

## Verification

- Five new MockMvc endpoint tests failed before the fix with SQL grammar errors, then passed after it. The checkout integration class also checks populated customer and Store lists, Store isolation, and reconciliation ordering and scope.
- On a disposable MySQL 8.4 instance, the five live requests returned 500 on dev and 200 with the fix for an empty fixture. The live check did not verify populated result ordering.
- Focused checkout integration: 26 tests passed. MySQL CI group: 108 passed on rerun. The first MySQL attempt had eight errors because the restore helper was not executable; an executable copy in the temporary directory resolved the environment issue.
- Black-box case IDs: TC-F12-001 through TC-F12-005. The generator trace check returned `missing: []`; see the reconciliation caveat above.
