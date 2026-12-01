# ROC-20261201-002 — F06 recommendation list performance

Date: 2026-12-01, Asia/Ho_Chi_Minh. Branch: Khoi/fix/f06-list-performance. Base: origin/dev 50ef3ef. Status: UNRELEASED.

Ranked listing evaluates live eligibility for the filtered source run before pagination. This change reads Store-scoped product, batch and sales facts in bounded groups per request, evaluates the existing rules against those facts, ranks candidates, and fetches source and review details only for the requested page. Current eligibility, ranking, filters, pagination, response fields and isolation are preserved. Detail and review use the existing single-candidate path. No migration or business decision is required.

On a disposable MySQL 8.4 scenario with 2,506 recommendations, 1,189 BUNDLE candidates and 20 measured requests after three warmups, the FE request for BUNDLE page 0 had p50/p95 4,816/4,886 ms before and 91.7/117.5 ms after. The profile request issued 11,369 SELECTs before and 18 after. Across ten page/filter variants, response JSON matched after excluding the live checkedAt timestamp. Local measurements and EXPLAIN plans are retained in the task evidence directory.

The ranked result still evaluates all candidates up to the existing 10,000-candidate limit. Live facts are read within the existing repeatable-read transaction. Focused query-bound regression: 1 test PASS. Java 17 backend group: 525 tests PASS. MySQL 8.4 group: 108 tests PASS. The realistic seed completed its recommendation and campaign phases and encountered the known checkout HTTP 500 afterward.
