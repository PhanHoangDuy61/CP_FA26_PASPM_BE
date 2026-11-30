# ROC-20261130-002 — F09 cold-start highlights

Date: 2026-11-30 / Asia/Ho_Chi_Minh. Branch: `Khoi/feat/f09-cold-start-highlights`, based on `0581b24`; `origin/dev` @ `f6f887e` merged in (merge commit). Status: UNRELEASED.

## Scope

Implements [DEC-20261130-02](../../decisions/2026-11-30/DEC-20261130-02-f09-cold-start-highlights.md). F09 fallback home adds PUSH_PRIORITY, SEASONAL and NEW_ARRIVALS. Active campaigns return empty highlights. NEW_ARRIVALS uses descending Product ID as the insertion-order proxy because Product has no creation timestamp. No migration or F03–F08 business rule changes.

## Verification

- Test-first run of the new case failed because the highlights field was absent.
- Focused `StorefrontIntegrationTest`: 10 tests, 0 failures, 0 errors, 0 skipped on Temurin 17.
- Runtime OpenAPI export test: 1 test, 0 failures, 0 errors, 0 skipped. Schema only: on its base 118 paths / 147 operations; after merging `dev` (product images) 120 paths / 150 operations, unchanged by this record.
- CI backend group on Temurin 17: `./mvnw -o -B clean verify -Dtest="$(python3 .github/scripts/test-groups.py backend)"`, 507 tests, 0 failures, 0 errors, 0 skipped.
- Black-box cases TC-F09-017 and TC-F09-018 generated, NOT RUN.
- Hosted CI and MySQL integration: NOT RUN.
