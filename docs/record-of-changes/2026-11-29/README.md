# ROC-20261129 — Campaign promotions and bundle discounts

2026-11-29 / Asia/Ho_Chi_Minh.

## Record 001 — F07/F08 promotions, F09 offers and F10 bundle discounts

[Record 001](01-campaign-promotions-and-bundle-discounts.md): implements the PO-approved campaign product/bundle promotions and per-add bundle discount rules on `Duy/feat/promo-bundle-discounts`. Adds migrations V32/V33, additive F09/F10 response fields, contracts, product docs and OpenAPI (121 paths / 153 operations). Initial branch backend group: 514 tests pass; focused tests: 55 pass. After merging Dev on 2026-11-30, the full backend group passes 522 tests (0 failures/errors/skipped), including F02 Product Image tests. MySQL 8.4 was NOT RUN locally; CI for the merged branch is pending.
