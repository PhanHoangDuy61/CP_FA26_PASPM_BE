# ROC-20261203-001 — BUNDLE validation and purchase guard

Status: local baseline candidate, pending merge approval.

[DEC-20261203-01](../../decisions/2026-12-03/DEC-20261203-01-bundle-structural-validation.md) allows incomplete drafts and guards the selected-layout lifecycle, public projection, and cart. No Flyway migration or frozen-revision changes. Product Reuse remains outside this branch.

Local Backend foundation passed 535 tests. Live on a separate MySQL 8.4.13 copy (Flyway V37): one-product draft save and reload, READY 409, corrected bundle publish/activation, historical key 409, rollback protection, individual purchase, successful bundle purchase, and partial add after one component was blocked. The existing UAT database was preserved. Hosted checks for this unpublished branch and Product Owner manual UAT are pending.
