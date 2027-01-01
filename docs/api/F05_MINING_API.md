# Current contract — 2026-11-16

<a id="current-contract-2026-11-16"></a>

This section supersedes every older contract below where it conflicts. The current backend creates **EFIM-only** mining requests and has no benchmark or algorithm-comparison operation.

## Current contract update — 2026-12-09 (daily submission limit)

Decision: [DEC-20261209-01](../decisions/2026-12-09/DEC-20261209-01-store-and-mining-limits.md). Each authenticated user may create at most **3 persisted manual Mining requests per Store-local date**, across all Stores they may target. The date uses `paspm.store-time-zone` through `UtilityTimeZone` (default `Asia/Ho_Chi_Minh`); timestamps remain UTC.

- Every persisted request counts once, regardless of `PENDING`, `RUNNING`, `COMPLETED`, `FAILED` or a `TIMED_OUT` run. A timeout/failure after persistence consumes one attempt.
- Replaying the same `requestKey` with the same payload returns the existing request and does not enqueue or count again. A new key is a new request and is rejected once three are already persisted. Requests rejected before persistence are not counted.
- The check and insert are serialized by locking the authenticated `app_user` row in the same READ COMMITTED transaction. The count is per user, not per Store or role.
- Scheduled requests continue through the scheduler-specific path as `SYSTEM_SCHEDULER`; they do not consume a person's quota. The scheduler stays disabled by the existing 503 gate.
- The fourth new manual submission returns HTTP **429** using the common error envelope, for example `{"code":"MINING_DAILY_LIMIT_EXCEEDED","error":"User has already submitted 3 mining requests for 2026-12-09; the daily limit is 3"}`. Request/response DTOs and RBAC are unchanged.

## Lossless EFIM numeric bounds — 2026-11-17

For new requests, F05 preserves the existing scale-6/GCD conversion and applies signed-int32 checks to the values EFIM 2.67a actually accumulates: each serialized transaction utility, each Product's transaction-weighted utility (TWU), and the converted positive `minUtil`. A violation returns HTTP 400 with one of: `Transaction utility exceeds SPMF int32 capacity`, `Product <productId> TWU exceeds SPMF int32 capacity`, or `Converted minUtil exceeds SPMF int32 capacity`. Product TWU is accumulated with checked signed-64-bit arithmetic before comparison. A dataset is no longer rejected only because its global normalized total exceeds int32.

`RequestView.totalScaledUtility` is now a nonnegative signed 64-bit integer (`integer/int64` in OpenAPI). Percentage `minUtil` derivation and F06 frozen-evidence total validation use exact signed-64-bit totals. The database stores this total inside the existing frozen JSON input, not in an int32 total column; no Flyway migration or stored-data rewrite was required. The JSON property name and conversion version remain unchanged: old int-sized values deserialize as long and serialize identically, while new large totals are validated exactly. See [DEC-20261117-01](../decisions/2026-11-17/DEC-20261117-01-efim-aware-lossless-int32-guard.md) and [Record 015](../record-of-changes/2026-11-17/15-f05-efim-aware-int32-guard.md).

## Whole-đồng fallback for the SPMF input — 2026-11-19

[DEC-20261119-05](../decisions/2026-11-19/DEC-20261119-05-spmf-whole-dong-fallback.md) amends the bounds above. A new request first builds the exact input above (`conversionVersion: F03_SCALE6_GCD_INT32_DENSE_V1`, `conversionMode: LOSSLESS`); its text, hash, divisor and threshold are unchanged. **Only** if that input fails one of the three EFIM int32 bounds is a whole-unit input built instead:

1. Each frozen item weighted utility is rounded to **1 đồng**, `HALF_UP` (`setScale(0, HALF_UP)`). An item that rounds to 0 stays in its transaction with utility 0.
2. Transaction utility = the sum of that transaction's rounded items; Product TWU and the total are recomputed from these values only.
3. `ABSOLUTE` minUtil = `ceil(minUtilValue)`; `PERCENTAGE` = `ceil(minUtilValue × roundedTotal / 100)`.
4. The int32 guard is applied again. A second failure returns HTTP 400 with the bound and the mode, e.g. `Product <productId> TWU exceeds SPMF int32 capacity even after WHOLE_UNIT_HALF_UP rounding to 1 đồng` (also for transaction utility and converted minUtil). There is no further escalation (for example to thousands of đồng); that needs a new owner decision.

The frozen F03 snapshot is never rounded. A whole-unit request stores `conversionVersion: F03_WHOLE_UNIT_HALF_UP_INT32_DENSE_V1`, `utilityScale: 0`, `divisor: 1`, `conversionMode: WHOLE_UNIT_HALF_UP` and `roundingUnit: 1` in its frozen input; `totalScaledUtility`, `minUtilSpmf`, pattern `utilitySpmf` and `effectiveMinUtility` are then whole đồng, and pattern `utility` is đồng in both modes. Lossless frozen JSON keeps its previous fields. F06 reads frozen inputs by `conversionVersion`; any other version is rejected (409).

**Additive response fields** on `RequestView` and `RunView`: `conversionMode` (`LOSSLESS` | `WHOLE_UNIT_HALF_UP`; `null` only for an unknown stored version) and `roundingUnit` (`1` for whole-unit, `null` for lossless). Historical requests report `LOSSLESS`. No field was removed or renamed; no route changed (100 paths / 121 operations).

| Operation | Current behavior |
|---|---|
| `PUT /api/system/mining/config` | Accepts `minUtilMode`, `minUtilValue`, `expectedVersion`; algorithm is fixed to EFIM. `algorithm` is an unknown field (400). GET reports effective `algorithm: EFIM`, including before the first minUtil configuration. |
| `POST /api/mining/requests` | MERCHANDISER only, own Store, body `{requestKey,snapshotId}`; the new request has one EFIM run and is subject to the 3-per-user daily cap. |
| `POST /api/system/mining/requests` | SYSTEM_ADMIN only, body `{storeId,snapshotId,requestKey}`; `compareAlgorithms` is not accepted. The new request has one EFIM run, `comparisonStatus: NOT_REQUESTED` and is subject to the same per-user cap across Stores. |
| Schedule create/update | Request body has no `compareAlgorithms`; sending it is a 400. New schedule and occurrence writes store comparison disabled. Existing stored compare flags remain readable as legacy metadata but never affect future runs. |
| Benchmark routes | Neither `/api/mining/runs/{id}/benchmark` nor `/api/system/mining/stores/{storeId}/runs/{runId}/benchmark` is mapped; requests return 404. |
| Historical reads | Existing requests, HUI-Miner runs, comparison statuses, metrics and patterns remain readable. HUI-Miner execution support remains for already-created legacy work; no new API or scheduled submission selects it. `RunView` runtime/memory fields remain per-run execution telemetry, not a benchmark endpoint. |

Unknown request fields are rejected. No schema migration or historical data rewrite is required. Existing `mining_config_version.algorithm`, `mining_request.algorithms`, run rows and schedule/occurrence comparison metadata are retained for history and legacy dispatch.

---

# Historical F05 API documentation

> The dated contract, verification notes and examples below describe earlier implementations. They are retained as history; use the **Current contract — 2026-11-16** section above and the committed runtime OpenAPI export for current API behavior.

# F05 update — 2026-11-15 (uncommitted feature branch)

This section supersedes earlier System-Admin-only submission statements below. F03 Weight v2 is **not implemented** at Checkpoint 1; legacy F03 calculation/configuration remains unchanged.

| Method | Route | Roles | Result |
|---|---|---|---|
| POST | `/api/mining/requests` | MERCHANDISER, own Store | 202; current System Admin algorithm/minUtil policy |
| GET | `/api/mining/requests/{id}/progress` | MERCHANDISER, STORE_ADMIN, own Store | 200 scalar `ProgressView` |
| GET | `/api/system/mining/stores/{storeId}/requests/{requestId}/progress` | SYSTEM_ADMIN | 200; REQUESTS policy group; audited |

### Merchandiser submission
Bearer authentication required. JSON body: `{"requestKey":"f1065250-798b-4487-b86a-e3bfe868f9aa","snapshotId":123}`.
Both fields required; requestKey is a UUID, snapshotId is a positive integer. Store comes from the authenticated user's scope. Do not send storeId, algorithms, compareAlgorithms, minUtilMode or minUtilValue: unknown fields return 400. Response is the existing `RequestView`, with requestedBy identifying the Merchandiser and algorithms/minUtil captured from the current policy. The policy version is persisted on the request.

The current lambda policy is locked while capturing a **new** Merchandiser request. A snapshot lambda outside `[0, current lambdaMax]` returns 409: `{"error":"The lambda policy changed: this snapshot exceeds the current lambda maximum. Create a new snapshot within the current permitted range before submitting mining."}`. Its frozen JSON is never rewritten. A matching retry of an already committed requestKey returns the original request even if the policy subsequently changes; it does not create new work. A different payload under that key returns 409. The administrative route and its compareAlgorithms option remain unchanged and are not subject to the new Merchandiser-only lambda check.

Other responses: 401 unauthenticated; 403 unauthorized role (including Store Admin); 404 foreign/absent snapshot; 400 non-READY or numerically invalid snapshot; 409 unconfigured mining policy/key conflict; 503 unavailable SPMF. Queue rejection does not reject a durable request: it remains pending for database redispatch. No new public benchmark or System Admin raw-pattern access.

> **Superseded 2026-11-16 ([DEC-20261116-04](../decisions/2026-11-16/DEC-20261116-04-f05-efim-only-mining.md)).** New requests are EFIM-only. In the progress contract below, `algorithm = HUI_MINER`, the `COMPARING` stage and a `comparisonStatus` other than `NOT_REQUESTED` occur only on historical requests, or on a legacy two-run request reclaimed after the upgrade (`mining/MiningWorker.java:84`). The sample shows a historical HUI-Miner run.

### ProgressView fields and semantics
| Field | Type | Meaning |
|---|---|---|
| requestId, storeId | integer | Scoped request identity |
| status | string | Unchanged PENDING/RUNNING/COMPLETED/FAILED |
| stage | string | LEGACY, QUEUED, RUNNING, SAVING, COMPARING, COMPLETED, FAILED |
| stageStartedAt | ISO instant or null | Database timestamp of current stage; null for untouched legacy rows |
| currentRunId | integer or null | Current algorithm run; null in queued/comparison/terminal stages |
| algorithm | string or null | HUI_MINER or EFIM for the current run |
| attemptNo | integer | Request lease_fence; 0 before first claim, increases on recovery |
| completedSteps, totalSteps | integer | Derived at read time from run statuses/current stage |
| percent | integer | Floor(100 * completedSteps / totalSteps); 0 when no run rows |
| elapsedMs | integer or null | Database now minus current stage start, bounded at zero; not total request duration |
| timeoutMs | integer or null | Configured engine timeout only during RUNNING |
| comparisonStatus | string | Existing NOT_REQUESTED/PENDING/MATCH/FAILED/BLOCKED |

Example during first algorithm saving in a two-algorithm request:
```json
{"requestId":42,"storeId":3,"status":"RUNNING","stage":"SAVING","stageStartedAt":"2026-11-15T03:00:00Z","currentRunId":81,"algorithm":"HUI_MINER","attemptNo":1,"completedSteps":1,"totalSteps":5,"percent":20,"elapsedMs":12,"timeoutMs":null,"comparisonStatus":"PENDING"}
```

Each completed run contributes two steps. SAVING contributes one step for the active RUNNING run. Two algorithms add one comparison step; it counts only for MATCH or FAILED (comparison actually completed), not BLOCKED. Failed/timed-out algorithm runs contribute zero. Consequently FAILED may be below 100%, while a completed comparison mismatch may be 100% with FAILED status. Percent describes completed work, **not** success or an ETA, and may decrease on retry. Terminal elapsedMs is time since the terminal transition, not algorithm runtime. Legacy run statuses can still provide counts but stage/timing are not reconstructed.

Stage writes are fenced: claim atomically sets QUEUED; claimed algorithm RUNNING; separately committed SAVING before pattern persistence; COMPARING only for two algorithms; terminal status/stage written atomically. The read uses one scalar SQL query and does not deserialize any frozen input/configuration JSON. Foreign or absent requests return 404; the System Admin REQUESTS gate is checked before lookup and emits the existing audit format.

Scheduler configuration was not changed: keep schedule-dispatch-enabled unset/false; activation returns 503. No snapshot, historical request payload or stored recommendation JSON is rewritten.

---
## Prior contract and historical evidence

> **Status 2026-11-02 — merged into `dev` by PR #11 (`11973a0`).** The contract below is the current `dev` contract; the Core code was verified by `scripts/verify-option-b-macos.sh --run` (23/23 stages, see the [audit matrix](../reports/F03_F05_API_AUDIT_MATRIX_2026-11-02.md)). **Update 2026-11-02 (Scheduler branch, not yet on `dev`):** business decisions D1–D10 are confirmed and implemented (Flyway V18–V19, `GET /api/system/stores`, System Admin reads of snapshots/requests/runs, `SKIPPED` history, scheduler machine principal, lookback 7–365). Schedule activation still answers **503** unless an instance explicitly sets `paspm.mining.schedule-dispatch-enabled=true`; release sign-off is pending. `POST /api/mining/requests` and `GET /api/mining/runs/{id}/benchmark` are forbidden for every role. Sections that still describe the retired Merchandiser submit flow are labelled *legacy*.

<!-- docs-reorganization:notice -->
> **NEEDS_REVIEW — documentation review 2026-10-26.** Useful endpoint contracts coexist with dated deployment/verification summaries; source availability is separate from historical failure evidence. See [current navigation](../features/F05/README.md). Original results and business-rule text below are retained; this notice is not a new execution or approval.
<!-- /docs-reorganization:notice -->

> **Superseded 2026-11-16 ([DEC-20261116-04](../decisions/2026-11-16/DEC-20261116-04-f05-efim-only-mining.md)).** Everything from here on describes HUI-Miner + EFIM requests, `compareAlgorithms`, algorithm selection and the benchmark routes. These are history only; the current contract is at the top of this file.

# F05 Mining API Contract

## CURRENT BRANCH CONTRACT — Frontend handoff (2026-11-01)

> **Superseded (labelled 2026-11-26, DEC-20261126-03).** This section is historical. `POST /api/mining/requests` is **allowed for the Merchandiser** (own Store, body `{requestKey, snapshotId}`) since 2026-11-15, and mining is EFIM-only since 2026-11-16. Use the current contract at the top of this file.

This block supersedes any older text below that says a Merchandiser may submit mining or read benchmarks. Verified against `SecurityConfig`, the `@PreAuthorize` annotations and the merged-tree test run recorded in the [implementation report](../reports/PASPM_F03_F05_Implementation_Report.md); `openapi.json` is the runtime export of the merged backend (the two forbidden operations are marked `deprecated`).

| Method | Route | Allowed role | Status |
|---|---|---|---|
| GET | `/api/mining/snapshots` | MERCHANDISER, STORE_ADMIN (own Store) | Ready |
| GET | `/api/mining/requests`, `/api/mining/requests/{id}`, `/api/mining/requests/{id}/runs` | MERCHANDISER, STORE_ADMIN (own Store) | Ready |
| GET | `/api/mining/runs/{id}`, `/api/mining/runs/{id}/patterns` | MERCHANDISER, STORE_ADMIN (own Store) | Ready |
| POST | `/api/mining/requests` | nobody (`denyAll`, always 403) | **Forbidden — do not call** |
| GET | `/api/mining/runs/{id}/benchmark` | nobody (`denyAll`, always 403) | **Forbidden — use the System Admin route** |
| GET / PUT | `/api/system/mining/config` | SYSTEM_ADMIN | Ready (versioned configuration) |
| GET | `/api/system/mining/stores/{storeId}/snapshots` | SYSTEM_ADMIN | **Ready (decision D1 confirmed 2026-11-02; default-enabled)**; READY snapshots of the selected Store (`Page<SnapshotView>`). 403 only if an operator removed group `SNAPSHOTS` |
| GET | `/api/system/mining/stores/{storeId}/requests`, `/requests/{requestId}` | SYSTEM_ADMIN | **Ready (D1, default-enabled)**; Store history (scheduled and manual) and request status (`Page<RequestView>`, `RequestView`) |
| GET | `/api/system/mining/stores/{storeId}/requests/{requestId}/runs` | SYSTEM_ADMIN | **Ready (D1, default-enabled)**; `RunView[]` |
| GET | `/api/system/mining/stores/{storeId}/runs/{runId}/patterns` | nobody | **Always 403 for System Admin (D1: patterns stay closed).** Use `GET /api/mining/runs/{id}/patterns` as a Store Admin or Merchandiser of the Store |
| POST | `/api/system/mining/requests` | SYSTEM_ADMIN | Ready; 202, idempotent per Store by `requestKey` |
| GET | `/api/system/mining/stores/{storeId}/runs/{runId}/benchmark` | SYSTEM_ADMIN | Ready |
| GET | `/api/system/stores` | SYSTEM_ADMIN | **Ready (D2)**; `Page<StoreView>` ordered by name then id; `page` 0.., `pageSize` 1..100 (default 20); a page past the end is an empty `items` list. **2026-11-23 (DEC-20261123-01):** additive fields (`slug`, `status`, …) and **ACTIVE Stores only by default**; see [Store management](F01_STORE_MANAGEMENT_API.md). Manual requests and schedule create/enable for an INACTIVE Store return 409 `STORE_INACTIVE`; the scheduler records its due fire times as `SKIPPED` (`STORE_INACTIVE`) |
| POST / GET | `/api/system/mining/schedules`, `/api/system/mining/schedules/{id}` | SYSTEM_ADMIN | Ready; new schedules are created **disabled**; `lookbackDays` optional (7–365; default 30 weekly / 90 monthly); `timeZone` must be the Store calendar zone `Asia/Ho_Chi_Minh` |
| PUT | `/api/system/mining/schedules/{id}` | SYSTEM_ADMIN | Edit / disable always work. **`enabled=true`: 200 only where the instance sets `paspm.mining.schedule-dispatch-enabled=true` (default `false` → 503 `Scheduled mining dispatch is not available`, nothing written)**; also 409 if no mining policy is configured |
| GET | `/api/system/mining/schedules/{id}/occurrences`, `.../occurrences/{occurrenceId}` | SYSTEM_ADMIN | Ready (history/read-only); statuses incl. `SKIPPED`; fields `failureMessage`, `skipReason` |

System Admin read routes: the Store is explicit in the path; an unknown Store, or a request or run that belongs to another Store, returns 404; `page>=0`, `pageSize` 1..100 else 400; DTOs are the same as the Store-scoped routes. They are read-only. **Decision D1 (confirmed 2026-11-02):** `SNAPSHOTS`, `REQUESTS` and `RUNS` are released to System Admin by default; **raw patterns are never released to System Admin** (that route answers 403 for every Store, known or not). An operator may only *remove* groups via `paspm.mining.system-store-read.routes` (`PASPM_MINING_SYSTEM_STORE_READ_ROUTES`); naming `PATTERNS` or an unknown group fails startup. Every cross-Store read writes an audit log line (`paspm.audit.system-store-read`: route, storeId, actor). Other roles keep 403 on these routes.

Scheduler state (decisions D3–D10 confirmed 2026-11-02, implemented, locally tested, **not release accepted**): the background dispatcher starts, and a schedule can be activated, only when the instance sets `paspm.mining.schedule-dispatch-enabled=true` (default `false`). Leave it unset in ordinary development and production: no scheduled run happens and the enable API answers 503. Policies: lookback 7–365 days (D3), Store calendar zone `Asia/Ho_Chi_Minh` (D4), month-end clamp (D5), latest-only catch-up with `SKIPPED` history (D6), 3 attempts at 15 s / 30 s with a stored final error (D7), frozen schedule/configuration versions (D8), executed as the scheduler machine principal (D9). See [the register](../decisions/PO_DECISION_REGISTER_F05_2026-11-01.md) and the [acceptance matrix](../reports/F05_SCHEDULER_ACCEPTANCE_MATRIX.md).

Frontend rule: a 403 on a role's own allowed route means a Store or role mismatch; never offer "Run mining" to a Merchandiser or Store Admin.

Verified implementation: Flyway V1–V19 (F05 tables from V9; configuration, durable dispatch and scheduling from V13–V19), F03 frozen snapshots, external SPMF 2.67a. This contract is based on the controllers, `SecurityConfig` and the runtime OpenAPI export (`openapi.json`), not on proposed routes. The older statement that "all eight operations executed via Swagger UI" is a dated 2026-10 result for the retired Merchandiser flow; see [verification](../features/F05/reference/F05_VERIFICATION.md) for that history only.

## Authentication and authorization

All routes require the F01 Bearer JWT (`Authorization: Bearer <accessToken>`). Roles:

| Role | Allowed F05 operations |
|---|---|
| SYSTEM_ADMIN | Mining configuration (read/write), manual Store-targeted mining request, benchmark, schedule administration and history. Store reads of snapshots, requests and runs (decision D1, default-enabled; raw patterns never), the Store picker `GET /api/system/stores` (D2), and schedule activation only on an explicitly enabled instance (D10). **No** access to the Store-scoped `/api/mining/**` routes (403). |
| MERCHANDISER | Read-only, own Store: snapshots, requests, runs, patterns. May create the F03 snapshots that F05 consumes. **Cannot** submit mining or read benchmarks. |
| STORE_ADMIN | Read-only, own Store, same routes as Merchandiser. |
| END_CUSTOMER | None. |

The Store of a Store user comes from the authenticated database user (`CatalogAccess`/`StoreScope`); never send `storeId` to `/api/mining/**`. System Admin routes carry `storeId` explicitly in the path or body. Anonymous or invalid token: 401; forbidden role: 403; missing or foreign snapshot/request/run: 404 (an unknown Store in a System Admin path is also 404). Lists return only the caller's Store, and request, run and pattern rows are protected by composite Store foreign keys. IDs are JSON integer numbers.

Base URL depends on the environment (local default `http://localhost:8080`). OpenAPI: `GET /v3/api-docs`; Swagger UI `/swagger-ui/index.html`. The committed `openapi.json` is a runtime export; select your own deployment base URL.

## Endpoint inventory

> **Superseded (labelled 2026-11-26, DEC-20261126-03).** This section is historical. `POST /api/mining/requests` is **allowed for the Merchandiser** (own Store, body `{requestKey, snapshotId}`) since 2026-11-15, and mining is EFIM-only since 2026-11-16. Use the current contract at the top of this file.

| Method | Route | Role | Response DTO | Purpose / side effect |
|---|---|---|---|---|
| GET | `/api/system/mining/config` | SYSTEM_ADMIN | `ConfigView` | Active algorithm and minUtil; `version=0` and null fields before first configuration |
| PUT | `/api/system/mining/config` | SYSTEM_ADMIN | `ConfigView` | Append a new version (`expectedVersion` optimistic lock; stale → 409). Existing requests keep their own frozen inputs |
| POST | `/api/system/mining/requests` | SYSTEM_ADMIN | `RequestView` | Durably capture frozen input under the current configuration version; enqueue bounded async work; 202; idempotent by `requestKey` |
| GET | `/api/system/mining/stores/{storeId}/runs/{runId}/benchmark` | SYSTEM_ADMIN | `BenchmarkView` | Measurement metadata and exact comparison status |
| GET | `/api/system/mining/stores/{storeId}/snapshots` | SYSTEM_ADMIN + D1 group `SNAPSHOTS` | `Page<SnapshotView>` | READY snapshots of the Store (D1; default-enabled) |
| GET | `/api/system/mining/stores/{storeId}/requests`, `/requests/{requestId}` | SYSTEM_ADMIN + `REQUESTS` | `Page<RequestView>`, `RequestView` | Store history and status (D1; default-enabled) |
| GET | `/api/system/mining/stores/{storeId}/requests/{requestId}/runs` | SYSTEM_ADMIN + `RUNS` | `RunView[]` | Algorithm runs (D1; default-enabled) |
| GET | `/api/system/mining/stores/{storeId}/runs/{runId}/patterns` | nobody | `Page<PatternView>` | **Always 403 for System Admin (D1)**; Store users read patterns on `/api/mining/runs/{id}/patterns` |
| POST, GET | `/api/system/mining/schedules`, `/{id}` | SYSTEM_ADMIN | schedule `View` | Create (always disabled) / read |
| GET | `/api/system/stores` | SYSTEM_ADMIN | `Page<StoreView>` | Store picker (D2); since DEC-20261123-01 more fields and ACTIVE Stores by default |
| PUT | `/api/system/mining/schedules/{id}` | SYSTEM_ADMIN | schedule `View` | Edit / disable; `enabled=true` → 503 unless the instance enables scheduling (D10) |
| GET | `/api/system/mining/schedules/{id}/occurrences`, `/{occurrenceId}` | SYSTEM_ADMIN | `Page<OccurrenceView>`, `OccurrenceView` | Read-only history |
| GET | `/api/mining/snapshots` | MERCHANDISER, STORE_ADMIN | `Page<SnapshotView>` | READY snapshot picker (own Store) |
| GET | `/api/mining/requests`, `/requests/{id}`, `/requests/{id}/runs` | MERCHANDISER, STORE_ADMIN | `Page<RequestView>`, `RequestView`, `RunView[]` | Own-Store history, status, runs (run ID ascending) |
| GET | `/api/mining/runs/{id}`, `/runs/{id}/patterns` | MERCHANDISER, STORE_ADMIN | `RunView`, `Page<PatternView>` | Run state/metrics; patterns by utility DESC, canonical key ASC |
| POST | `/api/mining/requests` | nobody | – | **Forbidden (`denyAll`, 403 for every role).** Retired Merchandiser submit |
| GET | `/api/mining/runs/{id}/benchmark` | nobody | – | **Forbidden (`denyAll`, 403 for every role).** Use the System Admin benchmark route |

GET routes return 200. `POST /api/system/mining/requests` returns 202 with durable request/run identifiers; it does not wait for mining, and the status may already be terminal if work finishes quickly. There is no delete, cancel, retry or upload route. A rerun needs a new `requestKey`. GET calls do not mutate snapshots, configurations or Products. Writes touch only F05 tables (configuration versions, requests, runs, patterns, schedules, occurrences). Backend temporary SPMF files never appear in DTOs.

### Availability by state

| State | Routes | Behaviour |
|---|---|---|
| Implemented and enabled by default | config, manual request, benchmark, Store-scoped reads, System Admin Store reads of snapshots / requests / runs (D1), Store picker `GET /api/system/stores` (D2), schedule create/read/edit/disable, occurrence history | Works with the right role |
| Implemented, closed by design | System Admin raw patterns `GET /api/system/mining/stores/{storeId}/runs/{runId}/patterns` (D1) | 403 always |
| Implemented but default-disabled | schedule activation (`enabled=true`) and the background dispatcher (D10) | 503 / thread not started unless `paspm.mining.schedule-dispatch-enabled=true` |
| Locally verified | all of the above (default suite, MySQL 8.4 + real SPMF, two-process crash/concurrency, macOS) | see the acceptance matrix; **GitHub CI not run**, native Linux not run, release sign-off pending |
| Deprecated or forbidden | `POST /api/mining/requests`, `GET /api/mining/runs/{id}/benchmark` | 403 for every role; `deprecated` in OpenAPI |


## Request validation

### `PUT /api/system/mining/config` (SYSTEM_ADMIN)

All four fields are required; unknown fields are rejected (400).

| Field | JSON type | Validation |
|---|---|---|
| algorithm | enum string | `HUI_MINER` or `EFIM` — the algorithm used by single-algorithm manual requests |
| minUtilMode | enum string | `PERCENTAGE` or `ABSOLUTE` |
| minUtilValue | decimal JSON number | Greater than 0, at most 24 integer and 6 fractional digits; `PERCENTAGE` additionally ≤ 100 (400 `Percentage minUtil must be in (0,100]`) |
| expectedVersion | integer | ≥ 0; must equal the current version (0 before the first configuration), otherwise 409 `Mining configuration version conflict` |

```http
PUT /api/system/mining/config
Authorization: Bearer <system admin token>
Content-Type: application/json

{"algorithm":"EFIM","minUtilMode":"PERCENTAGE","minUtilValue":0.5,"expectedVersion":0}
```

Response `ConfigView` (200): `{"version":1,"algorithm":"EFIM","minUtilMode":"PERCENTAGE","minUtilValue":0.5,"changedBy":1,"changedAt":"2026-11-02T08:00:00Z"}`. Every change inserts a new `mining_config_version` row; history is never rewritten. A change affects only requests created afterwards.

### `POST /api/system/mining/requests` (SYSTEM_ADMIN)

Required: `storeId`, `snapshotId`, `requestKey`; optional `compareAlgorithms`. Unknown fields are rejected.

| Field | JSON type | Validation |
|---|---|---|
| storeId | integer int32 | Positive, strict integer (strings and fractions rejected); unknown Store → 404 `Store not found` |
| snapshotId | integer int32 | Positive, strict integer; must be a READY F03 snapshot of that Store, otherwise 404 `Utility snapshot not found` |
| requestKey | string UUID | Unique per Store. Replaying the same `snapshotId`/`compareAlgorithms` returns the existing request (202); reuse with different values → 409 |
| compareAlgorithms | boolean, optional | `true` runs HUI-Miner and EFIM on identical bytes and compares them; absent or `false` runs the algorithm of the active configuration only |

The algorithm(s), `minUtilMode` and `minUtilValue` are **not** in the body: they come from the active mining configuration, read under a row lock when the request is captured, and are persisted with the request (the pinned configuration version cannot change afterwards). If no configuration exists yet the call returns 409 `Configure mining policy before execution`. A runtime that is not usable returns 503 with a diagnostic prefix (see "Backend deployment configuration").

```http
POST /api/system/mining/requests
Authorization: Bearer <system admin token>
Content-Type: application/json

{"storeId":3,"snapshotId":7,"requestKey":"009f3ef1-d4ba-4291-9854-b74c6878d26b","compareAlgorithms":true}
```

Response `RequestView` (202). The minUtil conversion described below is applied to the policy values.

### Retired body (legacy, route forbidden)

> **Superseded (labelled 2026-11-26, DEC-20261126-03).** This section is historical. `POST /api/mining/requests` is **allowed for the Merchandiser** (own Store, body `{requestKey, snapshotId}`) since 2026-11-15, and mining is EFIM-only since 2026-11-16. Use the current contract at the top of this file.

The former `POST /api/mining/requests` accepted `requestKey`, `snapshotId`, `algorithms`, `minUtilMode` and `minUtilValue` from a Merchandiser. That route now answers 403 for every role. Do not build a form for it.

Snapshot validation: complete frozen metadata/analysis date, READY status, Store ownership, known PRODUCT_ID_V1 mapping, scale6/HALF_UP, valid 64-hex source/matrix hashes, nonempty matrix, positive transaction/Product IDs and quantities, unique item per transaction, exact nonnegative weighted utilities, matching transaction/dataset totals, supported precision and bounded sizes. Product/transaction ownership is checked without reading their prices/scores. Old/new scoringVersion values are preserved metadata; neither expiry nor Weight is recalculated.

The version-specific original F03 matrixHash is retained as provenance. It is not regenerated from a newer DTO, which would falsely invalidate historical JSON. Validation checks persisted metadata/numerical consistency; the new inputHash pins the exact normalized execution bytes. This does not claim cryptographic reauthentication of all legacy snapshot content.

GET path `id` is a signed int64 request/run identifier. Missing/foreign/nonexistent values resolve to 404. Lists/pattern pages accept integer `page>=0`, `pageSize=1..100` (defaults 0/20). No server filter or custom sort parameter is implemented. Pattern pagination controls display only; it does not change minUtil or stop mining at Top N.

## Deterministic conversion and minUtil

1. Read only existing stored weighted utilities, transaction IDs and Product mapping in a repeatable-read transaction. Freeze input/mapping and snapshot metadata into MINING_REQUEST before enqueueing. A running worker never reloads current Product/configuration or F03 matrix.
2. Require stored values exact at scale6; F03 already applied HALF_UP. Reject unsupported finer precision, negative/null values or signed64 overflow; do not silently truncate or recalculate values.
3. Find GCD of all scale6 integers, using divisor1 for an all-zero dataset. Divide exactly by GCD. Dense SPMF IDs are assigned to sorted real Product IDs; transactions and IDs are sorted.
4. Recompute transaction utility solely by summing these normalized item utilities. Require each transaction utility and each Product TWU to fit signed int32, matching EFIM's input and per-item accumulation bounds. The global normalized total is signed int64 and may exceed int32.
5. PERCENTAGE: `ceil(minUtilValue * totalScaledUtility / 100)` using checked signed-64-bit arithmetic. ABSOLUTE: `ceil(minUtilValue * 10^6 / divisor)`. Require positive signed int32 `minUtilSpmf`; overflow returns `Converted minUtil exceeds SPMF int32 capacity`. Record `effectiveMinUtility = minUtilSpmf * divisor / 10^6`.
6. Both algorithms receive exactly the same text bytes/hash, dense mapping and threshold. Pattern utilities return in original units using the same exact divisor; no new rounding is introduced.

Zero-valued items were actually verified with both algorithms. Positive absolute thresholds on all-zero datasets can complete with no patterns. Percentage on total0 is rejected. A threshold above the maximum possible utility is valid and may yield an empty result. Suggested 0.2/0.5/1 percent presets are not business restrictions.

For the executed five-transaction fixture: original total96, scale6, divisor1000000, totalScaledUtility96. Absolute30 and percentage31.25 both produce minUtilSpmf30/effectiveMinUtility30. Each algorithm returns eight equivalent patterns.

## Response states, nullability and semantics

Request status: PENDING, RUNNING, COMPLETED, FAILED. Run status additionally includes TIMED_OUT. Comparison status: NOT_REQUESTED (one algorithm), PENDING, MATCH (exact complete canonical set+utility equality), FAILED (mismatch), BLOCKED (run failure/capacity/recovery prevents comparison). Successful empty results can be COMPLETED/MATCH with patternCount0. Completed individual runs can remain visible when the overall comparison/request failed; do not label that benchmark successful.

Run startedAt is null before claim. completedAt is null until terminal. Runtime, memory, environment and patternCount are null until measured/successful; failed runs may have no measurements. failureCode/failureMessage are null on successful/pending runs. Support is always null because the selected SPMF output does not measure it. Null is not zero. `expiryWindowDays` and timeZone inside historical F03 snapshot metadata can be null; frozen scores/evidence follow the F03 contract.

`utility` is weighted frozen utility summed for the Products when all co-occur, not revenue/support or a recommendation. `productIds` are real sorted Product IDs; dense SPMF IDs remain internal. Repeated equivalent patterns in different runs have different pattern IDs. Utilities/divisors and long IDs are JSON numbers; Frontend must preserve large-integer/decimal precision.

### Field/type inventory from runtime OpenAPI

### CreateRequest (legacy DTO of the forbidden route; kept for reference)

> **Superseded (labelled 2026-11-26, DEC-20261126-03).** This section is historical. `POST /api/mining/requests` is **allowed for the Merchandiser** (own Store, body `{requestKey, snapshotId}`) since 2026-11-15, and mining is EFIM-only since 2026-11-16. Use the current contract at the top of this file.

| Field | Type | Notes |
|---|---|---|
| requestKey | string (uuid) | Required |
| snapshotId | integer (int32) | Required |
| algorithms | string[] | Required |
| minUtilMode | string | Required; PERCENTAGE, ABSOLUTE |
| minUtilValue | number | Required; Positive value, at most 6 decimal places; PERCENTAGE in (0,100], ABSOLUTE in frozen weighted utility units |

### RequestView

F05 is asynchronous and status-driven: `PENDING` means queued; request terminal states are `COMPLETED` and `FAILED`, while `TIMED_OUT` is a run-level terminal state. Store users poll `GET /api/mining/requests/{id}` and its `/runs` route; System Admins poll the corresponding `/api/system/mining/stores/{storeId}/requests/{requestId}` and `/runs` routes. Poll at about 1–2 second intervals while nonterminal, then stop once the request is `COMPLETED` or `FAILED` and every run is `COMPLETED`, `FAILED`, or `TIMED_OUT`. Requests and runs are persisted for later reads after navigation or restart. Mining does not expose a measured intermediate item/transaction count, so no percentage is returned.

| Field | Type | Notes |
|---|---|---|
| requestId | integer (int64) | See state/business rules above |
| storeId | integer (int32) | See state/business rules above |
| requestedBy | integer (int32) | See state/business rules above |
| requestKey | string (uuid) | See state/business rules above |
| snapshotId | integer (int32) | See state/business rules above |
| algorithms | string[] | See state/business rules above |
| minUtilMode | string | PERCENTAGE, ABSOLUTE |
| minUtilValue | number | See state/business rules above |
| minUtilSpmf | integer (int32) | See state/business rules above |
| effectiveMinUtility | number | See state/business rules above |
| status | string | PENDING, RUNNING, COMPLETED, FAILED |
| comparisonStatus | string | NOT_REQUESTED, PENDING, MATCH, FAILED, BLOCKED |
| snapshotHash | string | See state/business rules above |
| inputHash | string | See state/business rules above |
| conversionVersion | string | See state/business rules above |
| utilityScale | integer (int32) | See state/business rules above |
| roundingMode | string | See state/business rules above |
| divisor | integer (int64) | See state/business rules above |
| totalScaledUtility | integer (int64) | Nonnegative global normalized total; may exceed signed int32 |
| transactionCount | integer (int32) | See state/business rules above |
| distinctItems | integer (int32) | See state/business rules above |
| inputBytes | integer (int32) | See state/business rules above |
| snapshot | SnapshotView | See state/business rules above |
| createdAt | string (date-time) | See state/business rules above |
| conversionMode | string, nullable | `LOSSLESS` or `WHOLE_UNIT_HALF_UP` (2026-11-19, additive) |
| roundingUnit | number, nullable | `1` (đồng) for `WHOLE_UNIT_HALF_UP`, `null` for `LOSSLESS` (2026-11-19, additive) |

### RunView

| Field | Type | Notes |
|---|---|---|
| runId | integer (int64) | See state/business rules above |
| requestId | integer (int64) | See state/business rules above |
| storeId | integer (int32) | See state/business rules above |
| snapshotId | integer (int32) | See state/business rules above |
| algorithm | string | HUI_MINER, EFIM |
| attemptNo | integer (int32) | See state/business rules above |
| libraryVersion | string | See state/business rules above |
| status | string | PENDING, RUNNING, COMPLETED, FAILED, TIMED_OUT |
| minUtilSpmf | integer (int32) | See state/business rules above |
| inputHash | string | See state/business rules above |
| conversionVersion | string | See state/business rules above |
| startedAt | string/null (date-time) | Nullable |
| completedAt | string/null (date-time) | Nullable |
| runtimeMillis | integer/null (int64) | Nullable |
| memoryMiB | number/null (double) | Nullable |
| memoryMethod | string | See state/business rules above |
| runtimeMethod | string | See state/business rules above |
| environment | string/null | Nullable; successful SPMF runs include `outputBytes=<actual output file size>` as an additional diagnostic segment. This is metadata within the existing string, not a new response field. |
| patternCount | integer/null (int32) | Nullable |
| failureCode | string/null | Nullable |
| failureMessage | string/null | Nullable |
| conversionMode | string, nullable | Derived from `conversionVersion`: `LOSSLESS` or `WHOLE_UNIT_HALF_UP` (2026-11-19, additive) |
| roundingUnit | number, nullable | `1` for `WHOLE_UNIT_HALF_UP`, `null` for `LOSSLESS` (2026-11-19, additive) |

### PatternView

| Field | Type | Notes |
|---|---|---|
| patternId | integer (int64) | See state/business rules above |
| runId | integer (int64) | See state/business rules above |
| productIds | integer (int32)[] | See state/business rules above |
| utility | number | See state/business rules above |
| utilitySpmf | integer (int32) | See state/business rules above |
| patternSize | integer (int32) | See state/business rules above |
| supportCount | integer/null (int32) | Nullable; Not measured by SPMF; always null |

### BenchmarkView

| Field | Type | Notes |
|---|---|---|
| run | RunView | See state/business rules above |
| snapshotHash | string | See state/business rules above |
| transactionCount | integer (int32) | See state/business rules above |
| distinctItems | integer (int32) | See state/business rules above |
| inputBytes | integer (int32) | See state/business rules above |
| divisor | integer (int64) | See state/business rules above |
| utilityScale | integer (int32) | See state/business rules above |
| effectiveMinUtility | number | See state/business rules above |
| comparisonStatus | string | See state/business rules above |
| repetitionPolicy | string | See state/business rules above |

### ManualRequest

| Field | Type | Notes |
|---|---|---|
| storeId | integer (int32) | Required, positive |
| snapshotId | integer (int32) | Required, positive, READY snapshot of that Store |
| requestKey | string (uuid) | Required |
| compareAlgorithms | boolean | Optional; default false |

### ConfigRequest / ConfigView (`/api/system/mining/config`)

| Field | Type | Notes |
|---|---|---|
| algorithm | string | `HUI_MINER`, `EFIM`; null in the view at version 0 |
| minUtilMode | string | `PERCENTAGE`, `ABSOLUTE`; null at version 0 |
| minUtilValue | number | > 0; null at version 0 |
| expectedVersion | integer | Request only; must equal the current `version` |
| version | integer (int64) | View only; 0 = never configured |
| changedBy | integer/null | View only; System Admin user id |
| changedAt | string/null (date-time) | View only |

### PageRequestView

| Field | Type | Notes |
|---|---|---|
| items | RequestView[] | See state/business rules above |
| page | integer (int32) | See state/business rules above |
| pageSize | integer (int32) | See state/business rules above |
| totalElements | integer (int64) | See state/business rules above |

### PageSnapshotView

| Field | Type | Notes |
|---|---|---|
| items | SnapshotView[] | See state/business rules above |
| page | integer (int32) | See state/business rules above |
| pageSize | integer (int32) | See state/business rules above |
| totalElements | integer (int64) | See state/business rules above |

### PagePatternView

| Field | Type | Notes |
|---|---|---|
| items | PatternView[] | See state/business rules above |
| page | integer (int32) | See state/business rules above |
| pageSize | integer (int32) | See state/business rules above |
| totalElements | integer (int64) | See state/business rules above |

### SnapshotView

| Field | Type | Notes |
|---|---|---|
| snapshotId | integer (int32) | See state/business rules above |
| storeId | integer (int32) | See state/business rules above |
| createdBy | integer (int32) | See state/business rules above |
| rangeStart | string (date) | See state/business rules above |
| rangeEnd | string (date) | See state/business rules above |
| asOfDate | string (date) | See state/business rules above |
| configuration | FrozenConfiguration | See state/business rules above |
| sourceHash | string | See state/business rules above |
| matrixHash | string | See state/business rules above |
| totalWeightedUtility | number | See state/business rules above |
| roundingScale | integer (int32) | See state/business rules above |
| status | string | See state/business rules above |
| createdAt | string (date-time) | See state/business rules above |
| warnings | string[] | See state/business rules above |

### FrozenConfiguration

| Field | Type | Notes |
|---|---|---|
| config | WeightConfig | See state/business rules above |
| lambdaPolicy | LambdaPolicy | See state/business rules above |
| effectiveCoefficients | EffectiveCoefficients | See state/business rules above |
| analysisDate | string (date) | See state/business rules above |
| source | string | See state/business rules above |
| utilityScale | integer (int32) | See state/business rules above |
| roundingMode | string | See state/business rules above |
| itemMapping | string | See state/business rules above |
| timeZone | string | Nullable |

### WeightConfig

| Field | Type | Notes |
|---|---|---|
| enableStock | boolean | See state/business rules above |
| enableExpiry | boolean | See state/business rules above |
| enableSeason | boolean | See state/business rules above |
| alpha | number | See state/business rules above |
| beta | number | See state/business rules above |
| gamma | number | See state/business rules above |
| lambda | number | See state/business rules above |
| expiryWindowDays | integer (int32) | Nullable; Legacy Store setting; ignored by v1.2 scoring. Product.expiryPushDays is authoritative |
| version | integer (int64) | See state/business rules above |
| scoringVersion | string | See state/business rules above |

### LambdaPolicy

| Field | Type | Notes |
|---|---|---|
| lambdaMin | number | See state/business rules above |
| lambdaMax | number | See state/business rules above |
| version | integer (int64) | See state/business rules above |

### EffectiveCoefficients

| Field | Type | Notes |
|---|---|---|
| alpha | number | See state/business rules above |
| beta | number | See state/business rules above |
| gamma | number | See state/business rules above |

## Per-endpoint examples and behavior

### GET `/api/mining/snapshots`

MERCHANDISER/STORE_ADMIN, own Store. No request body and no business-data mutation.

Query: page=0, pageSize=20 by default; bounds above.

Response `Page<SnapshotView>`; full executed JSON: [snapshot_list_response.json](../frontend_handoff/F05_examples/snapshot_list_response.json). These files contain complete real response bodies with synthetic QA IDs; replace IDs for your Store.

Success 200. Errors: 401/403; detail routes/snapshot submission may return 404. Invalid payload/pagination:400; POST key conflict:409; unavailable/unverified SPMF:503. Verification: automated tests in the [audit matrix](../reports/F03_F05_API_AUDIT_MATRIX_2026-11-02.md); the 2026-10 Swagger UI execution is historical.

### POST `/api/mining/requests` — FORBIDDEN

`denyAll()`: 403 for every role (anonymous 401). Retired Merchandiser submit; kept mapped only so the refusal is explicit. Use `POST /api/system/mining/requests` (System Admin).

### POST `/api/system/mining/requests`

SYSTEM_ADMIN only. Body `ManualRequest` (see "Request validation"). Creates a durable request and one run per algorithm (one, or two when `compareAlgorithms=true`).

Response `RequestView` (202). Errors: 400 invalid body; 401/403; 404 unknown Store or snapshot; 409 `requestKey` reused with different values, or no mining configuration yet; 503 SPMF runtime unavailable (diagnostic prefix). Tests: `MiningIntegrationTest.systemAdminSubmitsFrozenPolicyForAnExplicitStoreWithoutLegacyBypass`, `concurrentDuplicateSubmissionsCreateOnlyOneRequestAndOneRunPerAlgorithm`, `MiningHttpMySqlTest`.

### GET `/api/mining/requests`

MERCHANDISER/STORE_ADMIN, own Store. No request body and no business-data mutation.

Query: page=0, pageSize=20 by default; bounds above.

Response `Page<RequestView>`; full executed JSON: [request_list_response.json](../frontend_handoff/F05_examples/request_list_response.json). These files contain complete real response bodies with synthetic QA IDs; replace IDs for your Store.

Success 200. Errors: 401/403; detail routes/snapshot submission may return 404. Invalid payload/pagination:400; POST key conflict:409; unavailable/unverified SPMF:503. Verification: automated tests in the [audit matrix](../reports/F03_F05_API_AUDIT_MATRIX_2026-11-02.md); the 2026-10 Swagger UI execution is historical.

### GET `/api/mining/requests/{id}`

MERCHANDISER/STORE_ADMIN, own Store. No request body and no business-data mutation.

Path id: request ID for `/requests/{id}` routes; run ID for `/runs/{id}` routes.

No additional query parameters.

Response `RequestView`; full executed JSON: [request_response.json](../frontend_handoff/F05_examples/request_response.json). These files contain complete real response bodies with synthetic QA IDs; replace IDs for your Store.

Success 200. Errors: 401/403; detail routes/snapshot submission may return 404. Invalid payload/pagination:400; POST key conflict:409; unavailable/unverified SPMF:503. Verification: automated tests in the [audit matrix](../reports/F03_F05_API_AUDIT_MATRIX_2026-11-02.md); the 2026-10 Swagger UI execution is historical.

### GET `/api/mining/requests/{id}/runs`

MERCHANDISER/STORE_ADMIN, own Store. No request body and no business-data mutation.

Path id: request ID for `/requests/{id}` routes; run ID for `/runs/{id}` routes.

No additional query parameters.

Response `RunView[]`; full executed JSON: [runs_response.json](../frontend_handoff/F05_examples/runs_response.json). These files contain complete real response bodies with synthetic QA IDs; replace IDs for your Store.

Success 200. Errors: 401/403; detail routes/snapshot submission may return 404. Invalid payload/pagination:400; POST key conflict:409; unavailable/unverified SPMF:503. Verification: automated tests in the [audit matrix](../reports/F03_F05_API_AUDIT_MATRIX_2026-11-02.md); the 2026-10 Swagger UI execution is historical.

### GET `/api/mining/runs/{id}`

MERCHANDISER/STORE_ADMIN, own Store. No request body and no business-data mutation.

Path id: request ID for `/requests/{id}` routes; run ID for `/runs/{id}` routes.

No additional query parameters.

Response `RunView`; full executed JSON: [run_response.json](../frontend_handoff/F05_examples/run_response.json). These files contain complete real response bodies with synthetic QA IDs; replace IDs for your Store.

Success 200. Errors: 401/403; detail routes/snapshot submission may return 404. Invalid payload/pagination:400; POST key conflict:409; unavailable/unverified SPMF:503. Verification: automated tests in the [audit matrix](../reports/F03_F05_API_AUDIT_MATRIX_2026-11-02.md); the 2026-10 Swagger UI execution is historical.

### GET `/api/mining/runs/{id}/patterns`

MERCHANDISER/STORE_ADMIN, own Store. No request body and no business-data mutation.

Path id: request ID for `/requests/{id}` routes; run ID for `/runs/{id}` routes.

Query: page=0, pageSize=20 by default; bounds above.

Response `Page<PatternView>`; full executed JSON: [patterns_response.json](../frontend_handoff/F05_examples/patterns_response.json). These files contain complete real response bodies with synthetic QA IDs; replace IDs for your Store.

Success 200. Errors: 401/403; detail routes/snapshot submission may return 404. Invalid payload/pagination:400; POST key conflict:409; unavailable/unverified SPMF:503. Verification: automated tests in the [audit matrix](../reports/F03_F05_API_AUDIT_MATRIX_2026-11-02.md); the 2026-10 Swagger UI execution is historical.

### GET `/api/mining/runs/{id}/benchmark` — FORBIDDEN

`denyAll()`: 403 for every role. Benchmarks are a System Admin duty.

### GET `/api/system/mining/stores/{storeId}/runs/{runId}/benchmark`

SYSTEM_ADMIN. Not covered by the D1 gate. Response `BenchmarkView`; example: [benchmark_response.json](../frontend_handoff/F05_examples/benchmark_response.json). 404 when the Store is unknown or the run belongs to another Store. Note that a System Admin can only learn a `runId` through the D1-gated routes (`REQUESTS`/`RUNS`) or from a Store user.


## Error examples

Application exceptions use the existing format:

```json
{"error":"Mining run not found"}
```

404 covers unknown/foreign records. Example 409: `{"error":"requestKey already used for a different mining request"}`. Example 400: `{"error":"Percentage minUtil must be in (0,100]"}`. The daily cap returns 429 `{"code":"MINING_DAILY_LIMIT_EXCEEDED","error":"…"}`. Examples captured from Swagger are in `F05_examples/error_*_response.json`. Security middleware may return an empty 401 body; do not require a JSON error body for every 401.

POST validation may fail with 400 before creating a request. Once accepted, execution failures are durable run statuses rather than a later HTTP error on the original POST. Examples: SPMF_FAILED, TIMED_OUT, OUTPUT_LIMIT, INVALID_OUTPUT, INVALID_METRICS, INTERRUPTED, EXECUTION_FAILED. GET itself still returns200 for an owned FAILED/TIMED_OUT run. Messages are sanitized and do not expose process logs, server paths, credentials or tokens.

## Lifecycle and benchmark methodology

Each Backend instance has one worker and eight waiting slots. The database is the durable dispatch authority: a full local queue leaves a PENDING request eligible for a later poll, rather than automatically failing it. Workers claim a time-limited database lease with a fencing token; expired owned RUNNING work can be recovered, while unowned historical RUNNING records require investigation. Terminal requests are not automatically replayed. HTTP requests use requestKey and normalized payload for idempotency. Worker startup requires Flyway. See the [worker architecture](../architecture/F05_WORKER_DISPATCH.md) for transaction boundaries, recovery limitations and the still-disabled scheduler.

Each successful run persists the complete normalized pattern batch and COMPLETED status atomically. Failed parsing/transaction rollback leaves no partial successful patterns. Pattern uniqueness uses per-run canonical-key hash; each pattern item has a Store-scoped Product FK.

Sequential child JVMs share input/minUtil, limits, binary fingerprint and environment. Runtime includes JVM startup and mining/IO, excludes common input preparation and Backend verification/persistence. SPMF sampled Java heap MiB is not RSS. One cold execution each, no warmup or repeated-trial performance conclusion. Pattern validation shares the execution timeout. Parent persistence is not an algorithm benchmark measurement. Exact canonical itemset and normalized integer utility equality is required for MATCH; order/count alone is insufficient. Conversion version and memory/runtime measurement methods are persisted for historical accuracy.

## Backend deployment configuration

The external JAR is not bundled in Git/backend artifact. Verified SPMF Main version2.67a, SHA256 `4aa468384693b2016b457ea310a08cc24aa83abd42d3169ad65b9027778dfe6a`, class major69 (Java25). Backend compiler release is17; configure a separate Java25 child executable if the Backend runs on17. A Java17-only host cannot execute this JAR. JAR licensing is upstream GPLv3; this change does not redistribute it. [Official SPMF distribution/license guidance](https://www.philippe-fournier-viger.com/spmf/developers.php).

| Property | Default / supported values |
|---|---|
| paspm.mining.spmf-jar | Empty; trusted absolute readable JAR path required; fingerprint pinned |
| paspm.mining.java-executable | Empty; explicitly configure a trusted absolute Java25+ executable independently from Backend Java17 |
| paspm.mining.timeout-millis | 60000; 1..300000 |
| paspm.mining.heap-mib | 256; 32..2048 |
| paspm.mining.max-patterns | 2000; 1..10000 |

Hard limits: **20,000 snapshot rows, 1,600 distinct Products, 4 MiB algorithm output, 64 KiB process log**. The prior 256-Product maximum was an application validation, not an EFIM limit; it was raised after a bounded 1,559-Product EFIM benchmark. A snapshot above the product limit is rejected before enqueueing with HTTP 400, `{"error":"Snapshot exceeds 1600 distinct products"}`. A matrix above the row limit is rejected with HTTP 400, `{"error":"Snapshot matrix exceeds mining row limit"}`. These bounds apply to new requests; saved historical requests and their frozen input are unchanged. F06's `FrozenEvidenceReader` uses the same item/row constants when validating a completed run. Numeric overflow rejected before enqueueing. Child commands use ProcessBuilder fixed arguments, never shell concatenation; temp files are cleaned on completion/failure/interruption. No temporary paths are exposed through APIs. Configure database connection/session timestamps consistently, normally UTC (`forceConnectionTimeZoneToSession=true` was used in isolated MySQL QA).

Update 2026-11-17: on Linux and macOS, the SPMF child receives a kernel file-size ceiling of 4 MiB; at the cap the result is failed as `OUTPUT_LIMIT` before any nonzero child exit is classified as generic SPMF failure. A Linux-container probe and a real EFIM output test both stopped at exactly 4,194,304 bytes (0-byte overshoot). The application poll remains as a secondary check; non-POSIX fallback behavior is still polling-based. The separate 64 KiB process-log bound remains polled. A 4,100-order / 18,040-row / 1,559-product **synthetic** F04 → F03 → F05 → F06 lifecycle passed with 3 EFIM patterns; it is not an authentic FoodMart snapshot. Authentic-data and production/hosted-CI limitations remain. See [the benchmark report](../testing/F05_FOODMART_SCALABILITY_BENCHMARK.md) and [Record 013](../record-of-changes/2026-11-17/13-f05-dense-acceptance.md).

The 2026-10-20 P0 correction quotes row_number in V7 and F04 SQL. Fresh MySQL8.4 V1–V9 and F04/F05 regression tests now pass. Existing applied V7 history needs controlled checksum reconciliation; see [V7 recovery](../setup/FLYWAY_MYSQL_V7_RECOVERY.md). No automatic repair or baselining occurs.

Before admitting new work, runtime preflight validates the pinned JAR, separately configured Java25+, actual SPMF version entrypoint and temporary storage. Invalid runtime returns HTTP503 using the existing error envelope, with diagnostic prefixes SPMF_JAR_NOT_CONFIGURED, SPMF_JAR_NOT_FOUND, SPMF_JAR_NOT_READABLE, SPMF_JAR_HASH_MISMATCH, SPMF_JAVA_NOT_FOUND, SPMF_JAVA_VERSION_UNSUPPORTED or SPMF_RUNTIME_UNAVAILABLE. Historical read APIs remain available. See [portable setup](../setup/F05_SPMF_RUNTIME_SETUP.md) for environment variables, caching and bounds.

F06 raw-pattern semantics and deferred scheduling are documented in [F05_F06_HANDOFF.md](../features/F05/reference/F05_F06_HANDOFF.md). No Frontend or F06 implementation was changed.


## Scheduler administration (decisions D1–D10 confirmed 2026-11-02; activation gated)

All routes require a valid SYSTEM_ADMIN bearer token (anonymous 401; other roles 403).

| Operation | Behaviour |
|---|---|
| `POST /api/system/mining/schedules` | 201; the schedule is created **disabled** (`enabled=false`, no `nextFireAt`, `version=1`) |
| `GET /api/system/mining/schedules?page=0&pageSize=20`, `GET .../{id}` | List (newest first) / read; `pageSize` 1..100 |
| `PUT /api/system/mining/schedules/{id}` | Body `{schedule, enabled, expectedVersion}`. Stale `expectedVersion` → 409; Store cannot change (400). `enabled=false` clears `nextFireAt`. `enabled=true` → see "Activation gate" |
| `GET .../{id}/occurrences?page&pageSize`, `GET .../{id}/occurrences/{occurrenceId}` | History, newest first |

**Schedule body** — `storeId` (positive int, must exist, else 404), `frequency` `WEEKLY`|`MONTHLY`, `dayOfWeek` 1–7 (weekly only) or `dayOfMonth` 1–31 (monthly only), `localTime` `HH:mm` (no seconds), `timeZone` (must equal the Store calendar zone, `Asia/Ho_Chi_Minh`; anything else → 400 naming the zone), `lookbackDays` (**optional**, integer 7–365; omitted → **30 weekly / 90 monthly**; outside the range → 400; UI presets 30, 60, 90, 180), `compareAlgorithms` (optional boolean; true runs HUI-Miner and EFIM and compares them).

**Recurrence** — the next fire time is the next occurrence of the rule strictly after the moment of activation/edit, in `Asia/Ho_Chi_Minh`. A month without day 29/30/31 fires on the month's last day, without drift. The analysis date is the Store calendar date of the fire time; the window is the `lookbackDays` complete days ending the day before it.

**Legacy rows** — a schedule stored with a lookback outside 7–365 or a zone other than the Store zone is returned unchanged by the read APIs, is **never reserved or run**, and becomes usable only after a valid edit (PUT with in-range values). Nothing is truncated or reinterpreted.

**Activation gate (D10)** — `enabled=true` is accepted only on an instance started with `paspm.mining.schedule-dispatch-enabled=true` (default `false`). Otherwise the answer is 503 `Scheduled mining dispatch is not available` before any write. With the gate on it also requires a configured mining policy (else 409). On success the schedule is persisted enabled with `nextFireAt` set and `version` incremented. The same flag starts the dispatcher (polls every 5 s). In a multi-instance deployment set the flag identically on every instance behind the API. With the flag on, `paspm.store-time-zone` must be `Asia/Ho_Chi_Minh` or the process refuses to start (D4).

**OccurrenceView** — `occurrenceId, scheduleId, storeId, scheduledAt, scheduleVersion, configVersion, actorId, rangeStart, rangeEnd, analysisDate, timeZone, compareAlgorithms, snapshotId, requestId, status, failureCode, failureMessage, skipReason, attemptCount, nextRetryAt, createdAt, updatedAt`.

| `status` | Meaning |
|---|---|
| `PENDING` | Reserved (or waiting for a retry at `nextRetryAt`); not yet prepared |
| `PROCESSING` | An instance holds the lease and is preparing the snapshot and request |
| `DISPATCHED` | The fresh F03 snapshot and the Mining Request exist; the request is running |
| `COMPLETED` | The request completed (HUI-Miner / EFIM runs and, if requested, the comparison) |
| `FAILED` | Terminal. `failureCode`: `HTTP_400` (e.g. no eligible data, incomplete F03 scoring inputs), `HTTP_403`, `HTTP_409` (reserved occurrence of a schedule that was disabled or edited before preparation; occurrence in another zone), `RETRY_EXHAUSTED` (3 attempts used), `MINING_FAILED` (the request failed), `PROCESSING_FAILED`. `failureMessage` is the final actionable cause (≤500 chars) |
| `SKIPPED` | A missed fire time superseded by a later one (D6). `skipReason` = `MISSED_SUPERSEDED_BY_LATER_OCCURRENCE`. No `actorId`, `snapshotId`, `requestId`, range or attempts |

Retry (D7): a retryable failure (HTTP 5xx such as an unavailable SPMF runtime, or a transient database error) returns the occurrence to `PENDING` with `failureCode=RETRYABLE_FAILURE`, `failureMessage` and `nextRetryAt` = +15 s after attempt 1 and +30 s after attempt 2; the third failed attempt is terminal `RETRY_EXHAUSTED`. Business errors are not retried. No e-mail or other notification exists; failures are visible here and in the server log.

**Executor (D9)** — `actorId` is the scheduler machine principal (`system-scheduler@paspm.invalid`, role `SYSTEM_SCHEDULER`), as are `utility_snapshot.created_by` and `mining_request.requested_by` of scheduled work. It never appears in `/api/users` or `/api/roles`. `createdBy`/`updatedBy` on the schedule remain the human audit fields.

**Changes while running (D8)** — every occurrence freezes `scheduleVersion` and `configVersion` when it is reserved. Disabling stops new reservations. A Mining Request that already exists runs to completion. A reserved occurrence that has not yet been prepared when its schedule is disabled or edited ends `FAILED/HTTP_409`.

**Catch-up (D6)** — after downtime only the latest missed fire time becomes `PENDING`; each older one is recorded `SKIPPED` in the same transaction that advances the cursor. A very long backlog is recorded in batches of at most 500 per transaction and continues until the latest fire time is reserved. There is no maximum catch-up age.

Evidence: [acceptance matrix](../reports/F05_SCHEDULER_ACCEPTANCE_MATRIX.md). Real-HTTP weekly and monthly activation, SKIPPED history, failure visibility, RBAC and Store isolation ran on MySQL 8.4 with the pinned SPMF 2.67a (Java 25) in `MiningScheduledActivationE2EMySqlTest`; two Backend processes and `kill -9` recovery in `MiningSchedulerMultiJvmMySqlTest`. These are local, opt-in results: they do not constitute release acceptance.

## Retail display contracts (2026-12-30)

SC-07. Poll progress using requestElapsedMs for total time including queue, frozen at terminal stage entry. stageElapsedMs aliases elapsedMs (time since stage entry). Missing stage timestamps can produce null. All durations are milliseconds.
