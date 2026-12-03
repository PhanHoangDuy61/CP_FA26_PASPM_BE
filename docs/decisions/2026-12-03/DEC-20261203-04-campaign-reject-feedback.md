# DEC-20261203-04 — Campaign rejection with feedback history

| Field | Value |
|---|---|
| Date / timezone | 2026-12-03 / Asia/Ho_Chi_Minh |
| Owner | Nguyễn Minh Khôi, Product Owner |
| Status | Approved in the Phase 2A implementation brief |
| Scope | F08 Campaign review and lifecycle |

## Decision

- Only Store Admins can reject a PUBLISHED campaign in their Store. Rejection requires the current campaign version and 5–1,000 Unicode characters of feedback after trimming.
- Rejection returns the campaign to DRAFT, increments its version and clears the decision, selected layout and decision report. The Merchandiser can make corrections and record a new decision. The campaign must be published again before activation.
- Reject, publish and activate check optimistic versions and serialize on the Store. Rejection leaves any existing ACTIVE campaign and its storefront projection in place.
- Every rejection atomically appends an immutable history entry with the rejected campaign version, selected layout revision, actor identity and role, feedback, previous and new statuses and action timestamp. The layout revision uses its existing Store, layout ID and layout version key.
- Store Admins and Merchandisers can read all rejection entries for campaigns in their Store, newest first. Existing withdrawal history remains readable by existing code, and withdrawal does not produce rejection feedback.

## Implementation

The workflow uses the existing DRAFT and PUBLISHED statuses and the append-only `campaign_history` table. The versioned `CAMPAIGN_REJECTION` evidence in `validation_result` identifies a rejection entry. The transaction writes the campaign update and history together. [F07/F08 API contract](../../api/F07_F08_LAYOUT_CAMPAIGN_API.md#campaign-rejection-and-feedback-history)
