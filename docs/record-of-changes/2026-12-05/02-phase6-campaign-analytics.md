# ROC-20261205-002 — Phase 6 Campaign Analytics

Status: UNRELEASED. Branch `Khoi/feat/phase6-campaign-analytics`.

- Applied the [approved Phase 6 revenue and refund decisions](../../decisions/2026-12-05/DEC-20261205-02-phase6-campaign-analytics.md) on the verified local Phase 4 checkpoints, Backend `92bf918` and Frontend `d8524bc`. Preserved separate recovery refs and earlier Manual PO UAT requirements.
- [F11 Campaign Analytics](../../api/F11_DASHBOARD_API.md) derives ACTIVE intervals and reads net F12 revenue, completed paid orders and V41 interactions in the staff member's Store. Missing historical coverage is reported explicitly. Existing recorded refunds are read only. F04 remains independent.
- The [F11 dashboard and Campaign Review handoff](../../frontend_handoff/F11_HANDOFF.md) describes campaign selection, deep linking, chart series, reporting dates and availability states.
- OpenAPI adds one route and one operation, from 146/182 to 147/183. No migration was added. The only lifecycle write change records the selected layout ID on future rollback history entries.
- See the [technical verification report](../../reports/PASPM_PHASE6_CAMPAIGN_ANALYTICS_VERIFICATION.md) for evidence, regression status and deferred acceptance.
