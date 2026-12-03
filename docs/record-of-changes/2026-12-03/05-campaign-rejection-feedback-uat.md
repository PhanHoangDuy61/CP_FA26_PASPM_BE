# ROC-20261203-005 — Rejection feedback UAT corrections

The Product Owner requested clearer dialog spacing, a trimmed character counter, and visibility of unresolved Store Admin feedback without scrolling into Campaign & Launch.

- Campaign responses derive the current warning from the latest PUBLISHED-to-DRAFT transition within the Store. A successful republish clears the warning. Opening the campaign, editing it, a failed publish, or reading its history does not clear it. Withdrawal after successful republish stays clear.
- Merchandisers see a **Changes requested** marker in the campaign selector. The selected campaign shows the current feedback and review references above the tabs. Its history remains accessible after republication and activation.
- The Reject Campaign dialog keeps visible focus and blocks invalid or pending submissions. It counts Unicode characters after trimming, as the Backend does. This is a refreshable workspace, without realtime notifications.
- Additive response field only. No migration, new lifecycle state or changes to previous history records.

See the [F07/F08 API contract](../../api/F07_F08_LAYOUT_CAMPAIGN_API.md#campaign-rejection-and-feedback-history) and [DEC-20261203-04](../../decisions/2026-12-03/DEC-20261203-04-campaign-reject-feedback.md).
