# Design assumptions

I know the Salesforce sales lifecycle at a high level but not its data model in detail, and I have not used HubSpot. So these are kept at the level of general integration behaviour that the design depends on, not detailed vendor rules. Each is tagged in DESIGN.md as **[verify An]**, and DESIGN.md section 9 picks out the three riskiest. If one turns out wrong, the fix should stay inside an adapter, not the core.

| # | What I assume | Why it matters | How I'd verify |
|---|---|---|---|
| A1 | Both Salesforce and HubSpot emit change events (CDC or webhooks) that the PBC can consume. | Without them the adapters must poll, which costs API budget and adds lag. | Vendor docs on change events and webhooks. |
| A2 | Both support partial updates per record: only the fields sent are changed, and fields left out are never nulled. | The PBC writes back only the canonical fields it owns. Without this it must resend whole records and risk overwriting other people's edits. | Vendor update API docs, then a sandbox test. |
| A3 | Every record has a stable ID and a last-modified time or version. | The cross-reference store needs the ID. Ordering and stale-update detection need the version. | Vendor object docs. |
| A4 | Change events can be duplicated, arrive out of order, or be missed, and both vendors can list records changed since a given time. | Idempotency and version checks handle duplicates and reordering. Reconciliation uses "changed since" to catch missed events. | Vendor event delivery and query docs. |
| A5 | Both vendors have API rate limits and signal them with HTTP 429 and a hint for when to retry. | Sizes the rate limiter and the retry policy. | Vendor API limits docs for the company's tier. |
| A6 | Normalised email identifies a Person and normalised web domain identifies an Organization well enough in both systems. | These are the matching keys. Shared domains or reused emails would cause wrong matches or duplicates. | Profile real data for collisions before go-live. |
| A7 | A deal in Salesforce has a clear won/closed signal, not just free-text stage names. | The closed-won flow and the Customer rule depend on it. | Salesforce docs and the company's pipeline setup. |
| A8 | The PBC can recognise changes caused by its own writes (by the user that made the change, or by comparing with the value it just wrote). | Prevents sync loops (echo guard). | Change event payload docs, plus the sync-state hash as a fallback. |
| A9 | The PBC's human users are one or two named PICs per department (Sales Ops, Marketing Ops, RevOps) plus the engineering on-call. Sales reps and marketers stay in their own tools. | Justifies a small operator web app for those PICs (record history, dead letters and replay, ambiguous matches, rejected changes) instead of giving everyone access or relying on engineers alone. | Confirm with Sales, Marketing and RevOps leads who would take on the PIC role. |
