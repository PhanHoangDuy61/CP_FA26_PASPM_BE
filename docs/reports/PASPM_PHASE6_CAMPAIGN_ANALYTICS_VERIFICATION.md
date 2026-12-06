# PASPM Phase 6 Campaign Analytics Verification

Date: 2026-12-05, Asia/Ho_Chi_Minh. Status: PHASE_6_READY_FOR_UAT. Manual PO UAT is pending.

## Verified scope

| Area | Evidence |
|---|---|
| Revenue recognition | `CampaignRevenueTest` and `CampaignRevenueMySqlTest` exercise exact activation and deactivation boundaries, before and after the interval, inactive gaps, multiple periods, timezone, paid without completion, completion without payment, cancelled/unpaid, persisted discounts and F04 duplication prevention. |
| Existing refunds | The same suites cover partial and full refunds, refunds before completion, at completion and after campaign end, invalid evidence and as-of behavior. A fully refunded completed order contributes one order and zero revenue. The live verification generated no refunds. |
| Coverage | `CampaignTimelineTest` and the dashboard integration tests cover missing or partial history and verified zero. Chrome displayed a verified zero on a cold-start campaign without Analysis and distinguished partial and unavailable historical campaigns. |
| Staff access | Real requests and API integration tests confirmed Store Admin and Merchandiser own-Store access, 403 for a wrong role and 404 for cross-Store access. |
| Checkout | The isolated test-only settlement runner brought order 1 to PAID/CONFIRMED. Analytics still showed zero until the order became COMPLETED, then showed 70,000 VND and one order on the Store-local date. An identical simulated settlement left FEFO stock and the F04 F12-origin count unchanged. Unconfigured SePay returned 503. |
| Interactions | Real Chrome actions from Guest and End-Customer persisted exactly five CLICK and one ADD_TO_CART_CLICK across the four supported types. A storefront render and reload generated zero events. Four concurrent identical retries returned 204 and preserved the six original database rows and their timestamps. |
| Responsive UI | Real Chrome passed at 390, 768, 1280 and 1440 px. The dashboard rendered the 70,000 VND total, four interaction types, status and activation history using the integrated Backend and MySQL. |

Activation intervals are half-open. Campaign revenue shows net Store activity during these periods. F08 offline simulation and F11 successful bundle additions retain their separate semantics. No impressions, conversion metrics, order attribution, or live payment-provider features were introduced.

## Lifecycle and preservation

- In the final integrated runtime, switching from Campaign 50 to 47 ended its first interval. Rolling back to 50 opened a second interval after a gap. Campaign 50 retained 70,000 VND, one completed paid order, five CLICK and one ADD_TO_CART_CLICK. Campaign 47 did not inherit any of these events. The historical retry of an accepted UUID returned 204 in the gap, while a new UUID for the old context returned 409. SQL confirmed that the original interval-scoped event identities and timestamps were preserved and that BUNDLE_ADDED remained a separate count of one.
- The live order used the saved standard price with zero discount. Persisted discount arithmetic and existing refund adjustments passed in the Analytics suites on H2 and MySQL. An unpaid cancelled order released the held reservation without adding revenue, changing stock or creating another F04 transaction.
- The before/after fingerprint files for the six earlier UAT databases match byte for byte, including authentication data. Earlier recovery references and the Phase 4 incident evidence were preserved.

## Execution evidence

Final evidence files are kept outside Git in the local `paspm-verification-evidence/2026-12-05-phase6-campaign-analytics/` directory and in `outputs/phase6-campaign-analytics-evidence/` in the workspace. The test database and service ports belong to the separate Phase 6 setup. Do not apply its fixture steps to an earlier UAT or shared database.

| Gate | Command or evidence |
|---|---|
| Java 17 backend | `./mvnw -o -B clean verify -Dtest="$(python3 .github/scripts/test-groups.py backend)" -Dlogging.level.root=ERROR`; `backend-gate.log`. |
| MySQL 8.4.13 | `./mvnw -o -B clean verify -Dtest="$(python3 .github/scripts/test-groups.py mysql)" -Dpaspm.test.mysql=true -Dlogging.level.root=ERROR` with throwaway datasource and restore privileges; `mysql-gate.log`. |
| Frontend | `npm ci`, `npm run lint` (runs `tsc --noEmit`), `npm test`, `npm run build`. Browser scripts are recorded in `frontend/REPORT.md`. |
| Chrome + MySQL | `chrome-interaction-analytics.json`, `chrome-analytics.json`, `phase6-interaction-active.json`, `phase6-live-checkout.json`, `frontend/live-chrome.json` and screenshots. |
| Runtime contract | Parsed the isolated runtime OpenAPI and compared operation inventories. The repository snapshot adds only the analytics operation and its four schemas. |

Final counts: Java 17 Backend **617 passed**, MySQL 8.4.13 **209 passed**, Frontend **1,019 passed**. Both Maven gates reported zero failures, errors and skips. MySQL verification includes V1–V41 and populated legacy upgrade coverage. Frontend lint/typecheck and build passed.

The legacy `f07-f11.live.browser.mjs` mixed-feature script was syntax-checked after its selector adjustment. The Phase 6 live browser and SQL verifiers exercised the affected reporting and deduplication paths against the isolated stack.

Browser fixture failures in `auth-session`, `f06` and `f06.complete` also reproduce on the untouched Phase 4 source. `f12.staff-orders` passed on rerun after one unexpected utility-configuration request during sign-in. Hosted CI was **NOT RUN**. Manual approval for Phases 2A, 2B, 3, 4 and 6 remains pending. Actual SePay webhook authentication, real-provider payment, multi-Store SePay and live payment remain **DEFERRED_BY_PO**.
