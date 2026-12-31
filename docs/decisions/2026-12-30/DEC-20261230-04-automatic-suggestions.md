# DEC-20261230-04 — Automatic suggestions

Approved by the Product Owner on 30 December 2026.

F07/F08 no longer expose campaign switches or PUT /api/campaigns/{id}/personalisation (404). Both V47 columns are true on creation. F09 offers both sections and accepts their signed events whenever the selected layout is READY on an ACTIVE campaign, regardless of flags or industry. Q6, Q7, ranking, limits, the ELECTRONICS and OTHER level 2 exclusion and history isolation remain in force. This amends DEC-20261229-01.

Discard paspm.suggestions.off. There is no switch or manual history action. Sign-out clears views. When Web Storage is blocked, guests can still browse and request suggestions with an empty viewed list. If storage is blocked on page load, the existing session recovery screen may appear first. Guests can choose “Go to sign in” to leave recovery and browse the public page. Sign-in, session recovery and logout retain their existing behaviour. Hide empty or failed sections.

F11 returns suggestionBreakdown when active, previously enabled or backed by at least one suggestion event. Otherwise omit it and show “Not available”. Keep these two lines separate from the four existing interaction totals.

Known F11 limitation — An older campaign with its saved flag set to false and no suggestion events shows zero clicks while ACTIVE. After it ends, F11 shows “Not available” even if shoppers saw suggestions. The system does not record impressions, so this state cannot establish whether the sections were displayed.
