# F11 — Retail Performance Dashboard API

**Backend implemented on `Khoi/feat/f11-dashboard-api`, stacked on F10 Part 2.** The frontend route `/store/dashboard` is the integration target. See [DEC-20261125-06](../decisions/2026-11-25/DEC-20261125-06-f10-f11-mvp-contract.md). The three panels can load and fail independently.

## Authorization and scope

Bearers with `STORE_ADMIN` or `MERCHANDISER` use the Store resolved from JWT. No Store ID or slug parameter for dashboard APIs. A foreign or absent explicitly selected snapshot, campaign or report returns 404 after the role check. Guest/invalid token returns 401, unauthorized role returns 403, and an inactive staff Store follows F01's 403 `STORE_INACTIVE` guard. Invalid pagination, dates or IDs return 400. Errors use `{"error":"…","code":"…"}` where a machine code applies. An empty Store query returns 200 with empty items or zero counts.

## Snapshot utility

`GET /api/dashboard/snapshot-utilities?page=0&pageSize=20&snapshotId=18` (operation ID `listDashboardSnapshotUtilities`). Optional positive `snapshotId`, page defaults to 0, page size 1–100. Returns READY same-Store snapshots ordered by createdAt and snapshotId descending. Read `totalWeightedUtility` from the stored snapshot header with six-decimal precision. F11 reads headers without loading utility matrix rows or snapshot configuration JSON. Utility is a score. The read model serves both roles without changing F03 access. Selecting an absent, foreign or unavailable snapshot returns 404.

```json
{
  "items": [
    {"snapshotId":18,"rangeStart":"2026-10-01","rangeEnd":"2026-10-04",
      "analysisDate":"2026-10-05","createdAt":"2026-11-25T05:00:00Z",
      "totalWeightedUtility":219.430000}
  ],
  "page":0,"pageSize":20,"totalElements":1
}
```

## Saved A/B simulations

Reuse **existing** `GET /api/campaigns`, `GET /api/campaigns/{id}/reports` and `GET /api/campaign-reports/{reportId}` with the [F07/F08 API](F07_F08_LAYOUT_CAMPAIGN_API.md). Both Dashboard roles can read same-Store campaigns and reports. Existing F08 write permissions still apply. Read saved reports including evaluated revisions, evaluation window, evaluation count, hit rate, bundle conversion, captured utility and priority coverage. Report V4 uses the actual A prefix and B product counts. Show the `nExceedsBaseline` case. Historical values remain as stored.

Illustrative excerpt of a single report layout row (the actual report has both A and B):

```json
{
  "simulated": true, "algorithmVersion": "OFFLINE_REPLAY_V4", "evaluationCount": 12,
  "layouts": [
    {
      "layoutId":91,"layoutVersion":1,"role":"A",
      "hitRate":{"numerator":6,"denominator":12,"rate":0.5},
      "bundleConversion":{"numerator":0,"denominator":12,"rate":0},
      "capturedUtility":{"numerator":30,"denominator":120,"rate":0.25},
      "priorityCoverage":0,"priorityCoverageDenominator":4
    }
  ]
}
```

## Bundle additions

`GET /api/dashboard/bundle-additions?from=2026-11-24&to=2026-11-25&campaignId=42` (operation ID `getDashboardBundleAdditions`).
`from` and `to` are supplied together as inclusive Store-local dates. Omit both for the last 30 days including today. Exactly 90 inclusive days is accepted. A 91-day window, reversed dates, invalid dates or supplying only one date returns 400 ([DEC-20261126-02](../decisions/2026-11-26/DEC-20261126-02-vnd-display-cart-cap-dashboard-window-merch-screens.md), Q-14). Provide dates as `YYYY-MM-DD`. `campaignId` is optional, must belong to the authenticated Store, and filters by the campaign captured on the event even if the campaign has since ended. The repository uses a UTC half-open boundary corresponding to the Store-local window and returns a row per day, filling missing days with zeros.

Main KPI counts successful `BUNDLE_ADDED` events by origin. Secondary KPI sums recorded **Product units actually added**. A bundle action that adds A ×1 and B ×1 is one action and two units. Rejected actions, skipped components, item removals, quantity edits and other cart actions contribute zero. No event rows, customer identities, or unrelated cart operations are returned. A valid empty window has both origin counts at zero. The response uses `campaignId: null` when the filter is omitted. A panel whose backend is unavailable shows an unavailable state and does not claim zero activity.

```json
{
  "from":"2026-11-24","to":"2026-11-25","timeZone":"Asia/Ho_Chi_Minh","campaignId":42,
  "totalAddActions":2,"addActionsByOrigin":{"MINED":1,"MANUAL":1},"totalAddedProductUnits":5,
  "days":[
    {"date":"2026-11-24","addActionsByOrigin":{"MINED":0,"MANUAL":0},"addedProductUnits":0},
    {"date":"2026-11-25","addActionsByOrigin":{"MINED":1,"MANUAL":1},"addedProductUnits":5}
  ]
}
```

```json
{"error":"Campaign not found"}
```

All counts are nonnegative int64. Rates are numeric shares or null. A null rate displays unavailable, and numeric zero displays 0%. Dashboard events come from F10 mutations; the report remains offline simulation. No revenue, benchmark or real-user conversion metrics. See [F11 handoff](../frontend_handoff/F11_HANDOFF.md).

## Phase 6 Campaign Analytics (local branch)

`GET /api/dashboard/campaigns/{campaignId}/analytics` accepts STORE_ADMIN and MERCHANDISER. It resolves the Store from the authenticated actor. A missing or foreign campaign returns 404. Invalid IDs return 400. Missing credentials return 401 and unauthorized roles or inactive Store return 403.

The response includes `campaignId`, `name`, `status`, nullable `selectedLayoutId`, `timeZone`, and `intervals` with `startAt`, nullable `endAt` and nullable `layoutId`. It reports independent `historyCoverage`, `revenueCoverage` and `interactionCoverage` as COMPLETE, PARTIAL or UNAVAILABLE.

- ACTIVE intervals come from persisted campaign transitions. They are half-open and exclude inactive gaps. A missing end on the current ACTIVE interval is null and the read uses the database clock. Missing historical evidence is explicitly unavailable or partial. No business lifecycle dates are synthesized.
- `storeRevenue`, `completedPaidOrders` and `dailyRevenue` use F12 only. Recognize when both successful payment history and completion have been recorded. For a transfer order the payment history is the SYSTEM settlement; for a pay-at-pickup order (moved out of `PENDING_PAYMENT` by Store Admin while unpaid) the Store Admin `COMPLETED` transition is both the payment and the completion (fixed 2026-12-19, ROC-20261219-001). Read the historical order total after discounts and subtract valid recorded refunds as of the read. A later refund adjusts the recognition day. `dailyRevenue[]` contains `{date,revenue}` for recognition days using the Store timezone. A verified empty result gives numeric zero and an empty series.
- V34 bounds revenue coverage and V41 bounds interaction coverage. Incomplete financial evidence makes the full period totals null. A post-V41 observable portion can be reported with PARTIAL tracking coverage. An empty interval on a known never-active campaign is verified zero.
- `totalClicks`, `totalAddToCartClicks`, and `interactionBreakdown[]` (`blockType`, `clicks`, `addToCartClicks`) include only the immutable recorded event types CLICK and ADD_TO_CART_CLICK. The four types are BANNER, BUNDLE, CROSS_SELL and FBT. A missing observation window gives null totals. BUNDLE_ADDED remains in its existing route.
- The metric describes Store revenue during time intervals. Campaign attribution, conversion, estimated utility and offline replay do not contribute.

Use existing valid full and partial refund rows recorded before or after completion. A fully refunded completed order contributes zero net revenue and counts as one order. The Analytics endpoint is read-only. The Phase 6 scope adds no refund UI, workflow, API or provider integration.


## Phase 3 · 29 December 2026

### Suggestion counts

## Automatic suggestions · 30 December 2026

F11 returns suggestionBreakdown when active, previously enabled or backed by at least one suggestion event. Otherwise omit it and show “Not available”. Keep these two lines separate from the four existing interaction totals.

## Layout history · 30 December 2026

The retired STOCK shelf is not an interaction type. Keep historical totals and the separate suggestion counts unchanged.
