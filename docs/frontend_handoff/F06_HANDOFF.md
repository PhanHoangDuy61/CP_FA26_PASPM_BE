# F06 React / TypeScript integration handoff

> **2026-11-15 — W2.** Eligibility JSON is now `EligibilityV2` (no `expiryPushDays`), expiry-push items are push-day based, every pre-W2 recommendation shows `inventoryChanged = true` once, and an ended-season line may appear in `explanation`. See [F03 W2 breaking changes](F03_W2_BREAKING_CHANGES.md) rows 12–14.

> **2026-12-28 — rules V2 (additive).** New: `GET /api/recommendations/summary`, `visibility`, `hiddenCount`, `analysis`, `ruleCheck`, `bannerTopN`. See the section at the end and [DEC-20261228-01](../decisions/2026-12-28/DEC-20261228-01-recommendation-rules-v2.md).

This handoff describes the implemented backend contract, checked against current recommendation controllers, records, rules, frozen-source reader and inventory services on 2026-10-20. It provides a workflow for frontend implementation; it does not claim implementation in FE or FE_Kien. The detailed wire types, exact field nullability and all nine operations are in [F06_RECOMMENDATION_API.md](../api/F06_RECOMMENDATION_API.md). No new F06 authentication flow is needed. Use backend Java17; the [existing runtime setup](../setup/F05_SPMF_RUNTIME_SETUP.md) applies when creating new F05 source runs. Independent F06 expiry and reading/generating from existing completed runs do not execute SPMF. Existing database V7 checksum reconciliation remains the separate [operator recovery workflow](../setup/FLYWAY_MYSQL_V7_RECOVERY.md).

## Connect and authorize

Configure the API base URL to `http://localhost:8080` for default local development, or the deployed backend origin. Swagger entry is `http://localhost:8080/swagger`; UI convention `/swagger-ui/index.html`; live OpenAPI `/v3/api-docs`. Use a same-origin development proxy if needed; do not assume browser cross-origin access is configured. Follow the [F01 handoff](F01_HANDOFF.md): POST `/api/auth/login` with email/password, keep `accessToken` in the existing session mechanism, send `Authorization: Bearer <token>`, and GET `/api/auth/me` to identify role. Send `Content-Type: application/json` for JSON mutations. Never submit a Store ID; the server derives it from the identity.

| Capability | MERCHANDISER | STORE_ADMIN |
|---|---|---|
| List/detail, config read, independent expiry alerts | Yes | Yes |
| Generate, approve, reject | Yes | No |
| Edit rule configuration | No | Yes |

SYSTEM_ADMIN and END_CUSTOMER cannot access F06. UI guards improve usability but backend authorization remains authoritative. Clear Store-scoped cached data when session/Store identity changes.

## Screens and end-to-end flow

1. **Completed mining run selection.** Reuse the [F05 workflow](F05_HANDOFF.md) and its own-Store run detail. Only a COMPLETED run is a generation source. Display run ID, snapshot, algorithm and provenance. F06 does not rerun SPMF or automatically create F03 snapshots.
2. **Generate dialog (Merchandiser).** Load GET `/api/recommendations/config` to explain current thresholds. Choose one or more unique BUNDLE/CROSS_SELL/FBT/BANNER values (maximum four); POST `/api/recommendations/generate` with `{miningRunId,types}`. Disable duplicate submission while pending. Show createdCount, reusedCount and skipped reasons. An HTTP 200 with zero candidates is a valid empty outcome.
3. **Run recommendation table.** GET `/api/recommendations?miningRunId=<id>&page=0&pageSize=20`. Offer only supported optional filters `snapshotId`, `type`, `reviewStatus`. Reset page to zero when filters/run change. Show server rank, type, Products, anchor, frozen utility, support/confidence, review state, current eligibility and warnings. Read totalElements for pagination, not items.length. Preserve server order; rank is calculated before pagination and may move after inventory changes.
4. **History view.** Omit miningRunId to request CREATED_DESC chronological history; rank is null. Label utility as belonging to its snapshot/source. Do not present a global utility ranking or add a client-generated business score.
5. **Detail/review drawer.** GET `/api/recommendations/{id}` on opening. Show generationEligibility beside currentEligibility; explain inventoryChanged; show all sources, snapshot/analysis date, policy/rule version, evidence, explanation and reviewHistory. For CROSS_SELL, render suggested targets as `productIds.filter(id => id !== anchorProductId)`. Resolve names through existing authorized Product data where available; keep IDs visible if a Product is unavailable.
6. **Review submission.** Only show decisions to Merchandiser while PENDING_REVIEW. A review note is optional; if supplied, it must be nonblank and <=1000 characters. Send `{expectedVersion:detail.version}` when the note is empty, or include `reason` when it has text, to `/{id}/approve` or `/{id}/reject`. Disable approval for non-ELIGIBLE current state, while allowing rejection; the backend performs another live approval check. Replace detail with the returned RecView and invalidate relevant lists. A successful response has rank null; do not overwrite table rank with a fabricated number.
7. **Rule settings (Store Admin).** GET config, edit the complete form, PUT config with its original expectedVersion. Bounds: maxBundleSize 2..256; minSupportCount >=1; minSupportRatio/minConfidence 0..1 and at most six decimals; minimumSellableQuantity >=1; bannerTopN 1..2000 (optional, the present value is kept when it is missing). The others are required. Defaults: 4, 2, 0.01, 0.50, 1, 20. Display 0.01 as 1% only in presentation; send fractional units. Retain exact decimal input rather than multiplying binary floats. On success replace the form's version with the returned version; existing recommendations retain their captured policy.
8. **Independent expiry panel.** GET `/api/recommendations/expiry-push?productId=<optional>&page=0&pageSize=20` without requiring mining. Show batch/Product, expiryDate, daysRemaining, remainingQuantity, Product expiryPushDays, status/warnings and server date/timezone/check time. No asOfDate selector is supported. Render page warnings even with no rows.
9. **Downstream use.** GET detail immediately before handing a recommendation to another feature; require APPROVED and readyForConsumption=true. Recheck at actual activation/fulfillment. Show unready approved records as approved but currently blocked. There is no F06 publish, campaign creation, discount, activation or reservation action to call.

Generation is synchronous: keep loading until the `POST /api/recommendations/generate` response arrives, then end loading and display `createdCount`, `reusedCount`, `recommendationIds` and `skipped`. HTTP 200 with zero candidates is completed success. Any request-level error ends loading as error and follows the shared error contract. No async job API or progress percentage exists for F06.

## Suggested client structure

Reuse the application's existing HTTP/session layer. Put the exact wire types from the API contract in the existing API types location; separate transport, query/cache hooks and presentation. Suggested query keys include session Store identity and every applied filter/page: `['f06','list',storeContext,params]`, `['f06','detail',storeContext,id]`, `['f06','config',storeContext]`, `['f06','expiry',storeContext,params]`. These are frontend design suggestions, not backend endpoints.

The following transport skeleton is illustrative for safely representable fixture numbers. Production clients must replace the numeric parser/serializer with the existing lossless adapter if int64/decimal values can exceed JavaScript precision. Never stringify an exact ID through Number; positive IDs/versions must still be emitted as JSON integer tokens, not quoted strings.

```ts
// RecView, RecPage, RecPolicy, RecGenerationResult and RecExpiryPage:
// use the exact interfaces in F06_RECOMMENDATION_API.md.
async function call<T>(path: string, token: string, init: RequestInit = {}): Promise<T> {
  const response = await fetch(`${apiBase}${path}`, {
    ...init,
    headers: { 'Content-Type': 'application/json', ...init.headers,
      Authorization: `Bearer ${token}` },
  });
  const text = await response.text();
  const body = text ? JSON.parse(text) : null;
  if (!response.ok) {
    throw Object.assign(new Error(body?.error ?? `Request failed (${response.status})`),
      { status: response.status });
  }
  return body as T;
}
const detail = await call<RecView>(`/api/recommendations/${id}`, token);
// Run from an explicit human decision handler, not an effect.
const approved = await call<RecView>(`/api/recommendations/${id}/approve`, token, {
  method: 'POST',
  body: JSON.stringify({ expectedVersion: detail.version, ...(reason.trim() ? { reason: reason.trim() } : {}) }),
});
```

React lifecycle: cancel stale GET requests using AbortController or the existing query library when run/filter/detail changes; preserve the last successful page during a refresh with a visible loading indicator. Submit mutations in event handlers, not mount effects (React StrictMode can replay effects). Repeated generation is deduplicated by the backend but must not be used to trigger automatic review. Refresh on drawer opening, after review/generation and when returning to the screen; no scheduler or push subscription is provided. Eligibility is checked at request time, so do not imply a freshness guarantee from polling.

## Rendering and business semantics

Utility is historical frozen weighted utility, not purchase probability. FBT support counts distinct frozen baskets; support and confidence ratios are six-decimal display values. Backend acceptance uses exact count comparisons. Do not compute score, threshold eligibility, stock availability, expiry E_i/Weight, rank or minUtil conversion in React. Display backend fields and explanations.

Null means unavailable/not applicable: render an em dash or explicit “unavailable”, never zero. Specifically account for nullable anchorProductId, reviewedBy/reviewedAt/reviewReason and reviewHistory[].reason, rank, evidence supportCount/supportRatio/anchorSupportCount/confidence and per-Product expiryPriorityScore. Arrays can be empty. Review status and eligibility are separate dimensions; readyForConsumption combines APPROVED with current ELIGIBLE. generationEligibility and historical review checks are immutable; currentEligibility changes on reads.

Stock is current sellable quantity, not historical transaction quantity. Expiry today is still sellable (expired only when the Store-local today is after expiryDate; changed 2026-11-24, DEC-20261124-01). Missing required active-batch metadata gives NEEDS_RECHECK. Product expiryPushDays defaults to 0, with no Store fallback; 0 disables expiry push. Expiry priority is separate from mining utility and cannot guarantee pattern inclusion. A changed fingerprint can reflect date rollover or metadata, not only quantity.

Equivalent completed runs on identical snapshot/input/threshold/utility reuse recommendation IDs and retain every provenance source. Different contexts remain distinct. Regeneration does not reopen APPROVED/REJECTED decisions. Show all source algorithms; do not infer that duplicate IDs indicate lost results.

## Error states and acceptance checks

- 400: show field/request error and retain editable input. JSON integer fields reject strings/fractions; unknown properties are invalid. pageSize is 1..100. No custom sort, search, scheduler or historical expiry-date parameter exists.
- 401: use the existing F01 session recovery and support an empty response body. 403: hide unavailable action and retain readable content when permitted. 404: report unavailable record without leaking other Store details.
- 409 on review: refetch detail and explain version/state change or current inventory block. Ask for a new deliberate human decision; never automatically substitute the new version and resubmit. APPROVED/REJECTED are final with no reopen/history-edit endpoint.
- 409 on config: refetch and let Store Admin reconcile changes before resubmitting. 409 on generation: display unfinished/inconsistent frozen source or the 10,000-candidate safety limit; for generation cap, choose fewer types; for a ranked scope above 10,000, narrow type or reviewStatus filters. Do not offer a frontend override.
- Network failure: retain inputs and refetch state before presenting a retry. Avoid claiming a review failed merely because its response was lost; it may already have persisted.

Frontend acceptance should cover both roles, forbidden roles, cross-Store 404, stale version conflict, stock changing between detail and approval, approved becoming unready, rejection while ineligible, repeated generation preserving final status, source dedup across algorithms, empty candidate/page/expiry results, null fields and timezone midnight boundary. This is a recommended integration checklist, not a claim that these UI scenarios have already executed.

Actual executed integration-test fixtures are available: [generate request](F06_examples/generate_request.json), [generate response](F06_examples/generate_response.json), [detail](F06_examples/detail_response.json), [list](F06_examples/list_response.json), [config](F06_examples/config_response.json), [approve request](F06_examples/approve_request.json), [approve response](F06_examples/approve_response.json), [conflict](F06_examples/conflict_response.json), [expiry push](F06_examples/expiry_push_response.json). Replace fixture IDs with target Store results. The exported generation fixture creates eight recommendations and records singleton skips. It is not a credential bundle or a claim of browser Swagger execution.

Verified on2026-10-20: Java17 clean verify210 PASS (63 F06 +147 regression), isolated MySQL V1–V10 and V9→V10,27 actual Swagger UI cases. The [verification report](../testing/reports/F06_VERIFICATION.md) separates these channels. The shared OpenAPI was exported from the actual test origin `http://localhost:18086`; set the Frontend target base URL for your environment. Frontend integration itself was NOT RUN; existing demo code was not changed. Inline requests are illustrative; linked JSON files are actual automated test exports.

## 2026-11-16 — Season-ended badge
Read `seasonEnded` and `endedSeasons: Array<{seasonId: number; name: string; endDate: string}>` from recommendation views. Display each ended season and preserve the existing explanation. These are additive live warning fields based on frozen season dates; they do not change historical eligibility and do not trigger any automatic mining or generation.

## Bàn giao sang Layout B

Đọc các đề xuất đủ điều kiện qua GET /api/layouts/recommendations?miningRunId=… và gửi các recommendationIds đã chọn qua POST /api/campaigns. Hiển thị và chọn theo nhóm Recommendation. Một Product có thể xuất hiện ở các nhóm khác nhau. Sử dụng quy tắc nhóm trùng của F07 cho các tập sản phẩm giống nhau trong cùng khu vực.

## 2026-12-28 — rules V2, evidence and run summary

- **Review list:** send `visibility=DEFAULT` with `miningRunId`; show `hiddenCount` and a filter that sends `visibility=HIDDEN`. Without the parameter the list is unchanged (ALL).
- **After a reload:** read `GET /api/recommendations/summary?miningRunId=…`. Show the number of groups first and the number of checks second. `null` means "Not available", never zero.
- **Generate again:** offer it when `generationState` is `RULES_CHANGED`. It never brings back a rejected group and never copies an approved one, so `createdCount` can be 0.
- **Card and detail:** `analysis.label`, every sentence of `analysis.summary` and `analysis.warning`. `analysis=null` shows "Not available". Lift, bond and `lowestPairLift` belong in "Analysis information", with the season of `analysis.products` next to the expiry or stock value. Do not build sentences in the frontend.
- **Older records:** show "Created under older rules" when `ruleCheck.createdUnderOlderRules` is true and explain `unmetReason`. An approved one stays usable.
- **New skip reasons:** `LIFT_NOT_ABOVE_ONE`, `BANNER_BELOW_TOP_N`. Show a neutral text for a reason you do not know.

## 2026-12-28 — Stock priority in eligibility

Accept `W2_EXPIRY_STOCK_SEASON_V1` next to `W2_EXPIRY_SEASON_V1` in `generationEligibility`, `currentEligibility` and review checks. Show "Stock Priority" with `priorityValue` when `prioritySource` is `STOCK`; otherwise keep "Expiry Priority Score". Both fields are absent in older evidence and for an unavailable Product. See the [contract](../api/F06_RECOMMENDATION_API.md).
