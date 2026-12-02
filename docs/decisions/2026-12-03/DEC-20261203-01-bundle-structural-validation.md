# DEC-20261203-01 — BUNDLE structural validation

Status: **Approved by the Product Owner on 2026-12-03**. This refines the whole-bundle eligibility rule in [DEC-20261125-06](../2026-11-25/DEC-20261125-06-f10-f11-mvp-contract.md).

- Each BUNDLE block needs at least two distinct Product IDs. Drafts can save and reload an incomplete block. Preview reports the block number and the correction required.
- The Backend rechecks structural validity on READY, decision, publish, activation and restoration of the selected Layout B. An eligible selected Layout A may proceed with an incomplete unused B. Existing block capacity, placement capacity, and recommendation provenance rules apply.
- F09 omits structurally invalid BUNDLE blocks from the public projection and issues no key. F10 rejects an old key for a structurally invalid block with `409 BUNDLE_UNAVAILABLE`, without changing the cart or recording a bundle event.
- Structural membership comes from the persisted revision. Current availability affects eligible quantities and what metadata F09 can expose. A valid block remains valid when some components become unavailable and F10 can add the remaining components.
- Existing frozen revisions and campaign history remain unchanged. Active campaigns retain their other placements and individual product purchasing. An invalid historical selection cannot be newly activated or restored.
- No schema change.
