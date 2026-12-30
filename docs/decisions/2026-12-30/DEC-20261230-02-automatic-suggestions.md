# DEC-20261230-02 — Automatic suggestions

Approved by the Product Owner on 30 December 2026.

F07/F08 no longer expose campaign switches or PUT /api/campaigns/{id}/personalisation (404). Both V47 columns are true on creation. F09 offers both sections and accepts their signed events whenever the selected layout is READY on an ACTIVE campaign, regardless of flags or industry. Q6, Q7, ranking, limits, the ELECTRONICS and OTHER level 2 exclusion and history isolation remain in force. This amends DEC-20261229-01.

Discard paspm.suggestions.off. There is no switch or manual history action. Sign-out clears views. Blocked storage supplies an empty viewed list so cart and order suggestions still work. Hide empty or failed sections.

F11 returns suggestionBreakdown when active, previously enabled or backed by at least one suggestion event. Otherwise omit it and show “Not available”. Keep these two lines separate from the four existing interaction totals.
