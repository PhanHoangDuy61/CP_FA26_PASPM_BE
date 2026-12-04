# ROC-20261204-001 — Phase 3 priority layouts

Status: PHASE_3_PARTIAL.

The isolated Phase 3 candidate adds source-aware campaigns, shared expiry and seasonal ranking, editable priority layouts, the System Admin capacity policy, independent offers per layout, and replay on actual saved A and B membership. The two lifecycle clarifications are recorded in [DEC-20261204-01](../../decisions/DEC-20261204-01-phase3-capacity-and-rollback.md). See the [API](../../api/F07_F08_LAYOUT_CAMPAIGN_API.md), [handoff](../../frontend_handoff/F07_F08_HANDOFF.md), and [schema notes](../../architecture/F07_F08_LAYOUT_CAMPAIGN_SCHEMA.md).

| Gate | Actual result |
|---|---|
| Java 17 backend group and OpenAPI export | 560 passed, zero failed/error/skipped |
| Java 17 fresh MySQL 8.4 LayoutCampaignMySqlTest and LayoutCapacityPolicyMySqlTest | 42 passed, zero failed/error/skipped |
| Existing populated MySQL schema upgrade | V38 to V40, with matching hashes for 99 layout revisions, 11 replay assumptions and 22 report-layout rows. Source fixture had no orders. |
| FE local checks | npm ci, type check, build and 993 automated cases passed. F07 and customer placement fixture browser scripts passed. |
| Live stack | Cold-start operational A, seasonal rank, reject and republish, below-cost approval and rollback, and discounted quote/order creation. Real EFIM and F06 approval. Actual unequal-size analysis comparison, zero-HUIM B, hybrid B, and effective selected-layout offer. A lowered capacity blocked activation without replacing the active storefront. Complete and partial Bundle pricing passed. Checkout rejected a stale quote. A live browser created an operational campaign, saved ranked evidence and marked A ready at 390 and 1440 px. |

The checkout order list returns HTTP 500 on MySQL in the current Phase 2 base because its independently prepared SQL separator fix is outside that base. Order creation, detail, and quote worked. The full black-box suite remains open, including FEFO across batches, the full hybrid layout composition and the complete browser-based lifecycle matrix. Hosted CI was not run. Historical fingerprints and local evidence remain outside Git.
