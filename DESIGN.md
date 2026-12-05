# DESIGN: Customer Identity & Lifecycle (a PBC between Sales and Marketing)

> **Status: draft v0.1.** Vendor-specific details (field names, API limits, lifecycle rules) are marked **[verify]**. I know the Salesforce sales lifecycle at a high level and have not worked with HubSpot. So I kept the vendor-neutral core (vocabulary, ownership, contracts, failure handling) firm and put the vendor detail behind adapters and mapping tables, where getting it wrong is cheap to fix. Section 9 lists the three riskiest assumptions. The full list, and how I'd check each, is in [DESIGN_ASSUMPTIONS.md](DESIGN_ASSUMPTIONS.md).

---

## 1. Capability definition

**Name:** Customer Identity & Lifecycle.

**What a business user would say:** "It keeps one answer to *who is this person or organization, and where are they in their relationship with us*. Sales and Marketing see the same answer in their own tools, and any team can ask for it without connecting to Salesforce or HubSpot."

**What it is not:**
- Not a CRM or a marketing tool. It does not replace either system's UI, workflows, or reporting.
- Not a deal-management service. Deals stay in the sales system. The PBC only uses deal *outcomes* to work out lifecycle.
- Not a data warehouse or a store of activity history (emails, calls, page views, campaign engagement).
- Not a consent or preference centre. Consent is read and passed on, never decided here.
- Out of scope for v1: Salesforce Lead objects (see Glossary: "lead"), quotes and products, and custom objects.

**Who owns and uses it:** engineering (the PBC team) owns and runs the service. A business owner (RevOps) owns the vocabulary and the field-ownership rules and approves schema changes (3.4). Its human users are one or two named PICs per department (Sales Ops, Marketing Ops, RevOps) plus the engineering on-call **[verify A9]**. Sales reps and marketers keep working in their own tools and never use the PBC directly.

## 2. Boundaries and ownership

**Principle:** ownership is decided **per field, not per record**, and the owner is the team whose process creates the fact. "Last write wins" is not used, because it is the cause of today's "nobody knows who wins".

| Entity / data | Source of truth | Why |
|---|---|---|
| **Organization**: name, domain, industry | Sales system (Salesforce) once the organization exists there. Before that (Marketing found it first), Marketing system (HubSpot). Ownership hands over to Sales for good at first sales engagement, meaning the organization is created in or matched to Salesforce. | Marketing usually finds organizations first. Sales owns them once they matter commercially, and Marketing enrichment after that is a *proposal*, not a write. The organization's identity belongs to neither vendor: the PBC issues the canonical `organizationId` and keeps the cross-reference to each vendor's record. |
| **Person**: name | Sales system for Persons linked to an Organization Sales owns, otherwise Marketing system | Same hand-over rule as Organization. |
| **Person**: email | Whichever system created the Person (first writer). Changes from either side are treated as an identity event, never a plain field update. | Email is a matching key, so silently changing it causes duplicates. |
| **Person**: consent / subscription status | Marketing system (HubSpot) | Legal and marketing process lives there. Sales system gets read-only copies. |
| **Deal**: stage, outcome | Sales system (Salesforce), one-way | Deals are a sales process. Marketing gets outcomes (as events), not edit rights. |
| **Lifecycle Stage** | **The PBC itself** (derived) | Neither tool should decide it alone. It is computed from facts (qualification, open deal, won deal), and the PBC writes the result to both tools. This is what fixes "lifecycle is wrong after closed-won". |
| Identity cross-references | The PBC | Only the PBC sees both systems. |

**Conflict resolution:**
1. **Owned field edited in the non-owner system:** the owner's value is re-applied, and the attempt is recorded. This is visible, not silent. Example: a HubSpot user edits the name of a Person whose name Salesforce owns.
   1. HubSpot's change event reaches the PBC through the HubSpot adapter.
   2. The PBC looks up the ownership config: `Person.givenName` / `familyName` for this Person is owned by the Sales system.
   3. The PBC does **not** send the change to Salesforce. It restores the owner's value in HubSpot with a partial update **[verify A2]**.
   4. It writes a `FieldChangeRejected` audit entry: who changed it, old and new value, and the reason ("owned by Sales system"). Optionally it sends the new value to the owner as a suggestion.

   *Echo guard:* the restore in step 3 makes HubSpot send another change event. The PBC ignores events caused by its own writes (the value equals what it just wrote, per the sync-state hash in section 5), so there is no loop **[verify A8]**. *UX:* to avoid surprising users, I'd make owned fields read-only in HubSpot where it allows that.
2. **Owned field edited in the owner system:** applied to the other system. Stale updates are dropped by comparing the source system's record version or modified timestamp **[verify A3]**.
3. **Lifecycle Stage edited by hand in either tool:** treated as a request. The PBC recomputes. If the manual value disagrees with the facts, the PBC value stands and a conflict is raised for RevOps.
4. **Lifecycle only moves forward automatically.** Moving backward (for example Customer to Former Customer) needs an explicit fact (all agreements ended), never a side effect of a later edit.
5. **Ownership table is configuration**, versioned with the schema, so moving a field from one owner to the other (like "Sales objects to HubSpot overwriting Industry") is a reviewed config change, not code.

## 3. Canonical schema and shared vocabulary

### 3.1 Glossary

| Term | Definition both teams accept |
|---|---|
| **Person** | A human we can identify, by at least an email address. |
| **Organization** | A company or institution that people belong to and that we might sell to. |
| **Deal** | A specific sales attempt with an Organization that has an amount and ends in Won or Lost. |
| **Lifecycle Stage** | How far an Organization or Person has progressed in its relationship with us, computed from facts. |
| **Prospect** | A Person or Organization we know about that nobody has qualified yet. |
| **Customer** | An Organization that has a signed contract with us that is still in force. *(v1 evidence: a **Won Deal**, assumed in force, because the PBC can't yet see contracts end. Section 8 replaces this with billing data.)* |

**Disputed words, and how they are resolved:**
- **"Lead":** to Sales it is a specific *record type* (an unqualified person not yet attached to an account). To Marketing it is a *stage* ("someone who filled a form"). **Resolution:** "lead" is not a canonical term. Canonically it is a *Person* in Lifecycle Stage *Prospect* or *Marketing Qualified*. Syncing the Salesforce Lead record type is a separate, later decision (out of scope v1).
- **"Account":** to Sales it means the company record. To Marketing it often means an ABM target list entry, or even a login. **Resolution:** the canonical term is **Organization**. "Account" is not used in the API.
- **"Customer":** Sales means *signed contract*, Marketing often means *bought anything, including a trial upgrade*. **Resolution:** canonical **Customer** follows the contract definition, because it drives revenue reporting. Marketing's broader meaning is kept as a separate fact, `hasPurchased`, and not as a stage. Who decides: a named owner per term (proposed: RevOps chairs, with one Sales and one Marketing lead), see 3.4. *(Today the PBC can only see Won Deals. A billing system would supply `hasPurchased` properly, see section 8.)*
- **"Qualified":** Marketing qualifies on interest (score, behaviour), Sales on fit and intent. **Resolution:** two distinct stages, **Marketing Qualified** and **Sales Qualified**. The bare word "qualified" is not used.

### 3.2 Canonical model (v1)

All identifiers are PBC-issued (`urn:cil:org:<uuid>`). Vendor IDs never appear in the model, the APIs, or the events. They live only in the cross-reference store (section 5).

**Inclusion rule:** a field is in v1 only if core logic uses it (matching, lifecycle derivation, ownership and conflict handling) or it shows a mapping or ownership rule this design depends on. Everything else waits for the promotion rule in 3.5, which keeps the model small and every field defensible.

**Organization**

| Field | Type | Required | Description | Notes |
|---|---|---|---|---|
| `id` | OrganizationId (urn) | Yes | PBC-issued identifier of the organization. | Never a vendor ID. |
| `displayName` | string | Yes | Name people use for the organization. | |
| `primaryDomain` | string (lower-case, no `www`) | No | Main web domain of the organization. | Matching key. |
| `industry` | Industry (enum, open) | No | Industry the organization operates in. | |
| `lifecycleStage` | LifecycleStage | Yes | Where the organization is in its relationship with us. | Derived by the PBC. |
| `hasPurchased` | boolean | Yes | Whether the organization has bought anything (Marketing's broader "customer"). | Derived. v1: true when a Won Deal exists, so it equals Customer until billing supplies purchases such as trial upgrades. |
| `extensions` | map&lt;namespace, object&gt; | No | Vendor-specific data with no canonical meaning. | See 3.5. |
| `version` | int | Yes | Record version, increases on every change. | PBC-assigned, monotonic. |

**Person**

| Field | Type | Required | Description | Notes |
|---|---|---|---|---|
| `id` | PersonId (urn) | Yes | PBC-issued identifier of the person. | Never a vendor ID. |
| `email` | string (normalised) | Yes | The person's email address. | Matching key. |
| `givenName` | string | No | First name. | |
| `familyName` | string | No | Last name. | |
| `organizationId` | OrganizationId | No | The organization the person primarily belongs to. | 0..1 in v1. |
| `lifecycleStage` | LifecycleStage | Yes | Where the person is in their relationship with us. | Derived by the PBC. |
| `consent` | object `{ marketingEmail: Granted \| Denied \| Unknown, updatedAt }` | No | Whether the person agreed to receive marketing email, and when that was last updated. | Owned by Marketing system. |
| `extensions` | map&lt;namespace, object&gt; | No | Vendor-specific data with no canonical meaning. | See 3.5. |
| `version` | int | Yes | Record version, increases on every change. | PBC-assigned, monotonic. |

**Deal** (read-only projection, owned by the Sales system)

| Field | Type | Required | Description | Notes |
|---|---|---|---|---|
| `id` | DealId (urn) | Yes | PBC-issued identifier of the deal. | Never a vendor ID. |
| `organizationId` | OrganizationId | Yes | The organization the deal is with. | |
| `stage` | DealStage | Yes | Business-level stage of the deal. | Mapped from each company's pipeline. |
| `outcome` | enum `Open \| Won \| Lost` | Yes | Whether the deal is still open, won, or lost. | Drives lifecycle derivation. |
| `extensions` | map&lt;namespace, object&gt; | No | Vendor-specific data, for example the raw value of an `Unmapped` stage. | See 3.5. |

**Enumerations:**
- `LifecycleStage`: `Prospect`, `MarketingQualified`, `SalesQualified`, `Opportunity`, `Customer`, `FormerCustomer`, `Disqualified`. Ordered for "forward only" except the last two. `FormerCustomer` is never set automatically in v1, because contract end is not visible. An operator sets it, or later the billing adapter does.
- `DealStage`: `Discovery`, `Qualification`, `Proposal`, `Negotiation`, `ClosedWon`, `ClosedLost`, `Unmapped`. A small, business-level list. Each company's real pipeline stages map onto it.
- `Industry`: `Technology`, `FinancialServices`, `Healthcare`, `Manufacturing`, `Retail`, `Education`, `PublicSector`, `ProfessionalServices`, `Unmapped`. A starter list owned by RevOps, extended through the minor-change process (3.4). Several vendor values may map to one canonical value (for example Banking and Insurance both become `FinancialServices`).
- Enums are **open**: consumers must accept values they don't know and treat them as "unknown" (rule in 3.4). Vendor-mapped enums (`DealStage`, `Industry`) include `Unmapped`, meaning a vendor sent a value with no canonical mapping yet; the raw value is kept in `extensions`. `LifecycleStage` has no `Unmapped`: the PBC derives it, so it is always known. An unrecognised vendor lifecycle value is treated as a manual edit (section 2, rule 3).

**Derivation of Lifecycle Stage for an Organization (core rule, used in the code slice):**
any Won Deal gives `Customer`. Otherwise any Open Deal gives `Opportunity`. Otherwise the highest stage of its Persons. When the last Open Deal is lost, an Organization that is not a Customer falls back to `SalesQualified` (having had a deal shows Sales qualified it). A Lost Deal never removes `Customer`. This is a backward move driven by an explicit fact, allowed by section 2 rule 4.

### 3.3 Vendor mapping tables

The Direction column shows which way a field flows. `SF → C` or `HS → C` means the PBC reads the field from the vendor into the canonical model, and `C → SF` or `C → HS` means the PBC writes it to the vendor. `both` means the PBC reads from whichever side owns the field (section 2) and writes to the other side.

**Salesforce ↔ canonical**

| Canonical | Salesforce (assumed) | Direction | Notes / lossy cases |
|---|---|---|---|
| Organization.displayName | Account.Name | SF → C, C → SF | 1:1 |
| Organization.primaryDomain | Account.Website | SF → C | **Lossy**: Website is a free URL. Normalised to domain. Multiple domains are not representable. |
| Organization.industry | Account.Industry (picklist) | both | Picklist values differ per org. Unmapped values go to `Unmapped` + extension. |
| Person.email | Contact.Email | both | 1:1 after normalisation |
| Person.givenName / familyName | Contact.FirstName / LastName | both | 1:1 |
| Person.organizationId | Contact.AccountId → xref | both | Resolved via cross-reference, never copied as an ID. |
| Deal.stage | Opportunity.StageName | SF → C | **Configurable map per org**: stage names are customer-defined. An unknown stage maps to `outcome` from IsClosed/IsWon and stage `Unmapped`, plus an alert. |
| Deal.outcome | Opportunity.IsClosed + IsWon | SF → C | Assumed to be more reliable than stage names **[verify A7]**. |
| Lifecycle Stage | (no single field) | C → SF | **Ambiguous**: I assume Salesforce has no standard lifecycle field on Account or Contact. Proposal: write to one custom field managed by the PBC. |

**HubSpot ↔ canonical**

| Canonical | HubSpot (assumed) | Direction | Notes / lossy cases |
|---|---|---|---|
| Organization.displayName | company.name | both | 1:1 |
| Organization.primaryDomain | company.domain | both | HubSpot may auto-create companies from email domains **[verify A6]**, which is a likely duplicate source. |
| Organization.industry | company.industry (enumeration) | both, per owner (section 2) | **Lossy**: HubSpot's industry list differs from Salesforce's picklist, so both map through the canonical `Industry` enum, and some detail is lost (several vendor values can map to one canonical value). Unmapped values go to `Unmapped` + extension. Once Sales owns the Organization, a HubSpot edit is rejected and restored (section 2, rule 1). HubSpot's value list **[verify]**. |
| Person.email | contact.email | both | Assumed unique in HubSpot **[verify A6]**. |
| Person.givenName / familyName | contact.firstname / lastname | both | 1:1 |
| Person.consent | subscription / opt-out properties | HS → C | **Lossy**: HubSpot has per-subscription-type consent. Canonical v1 keeps one flag. The rest goes to extensions. |
| LifecycleStage | lifecyclestage on contact and company | C → HS (PBC owns) | `subscriber` and `lead` both become `Prospect` (**lossy** inbound). `evangelist` has no canonical value and goes to `Customer` + extension flag. `FormerCustomer` has no HubSpot value, so it is written as `other` (**lossy** outbound). HubSpot may block moving a stage backward without clearing it first. |
| Deal.stage | deal.dealstage (per pipeline) | not synced in v1 | Deals stay in Salesforce. HubSpot gets lifecycle and outcome events only. |

An unknown vendor enum value is never dropped or guessed. It is mapped to `Unmapped`, the raw value goes to `extensions`, and a `MappingGap` metric is raised.

### 3.4 Versioning and change policy

- The schema is versioned with semver and published as JSON Schema in a registry (in the repo for this exercise).
- **Minor (additive):** a new optional field or a new enum value. Proposed by any team as a short RFC, approved by the **schema owners** (PBC tech lead plus one Sales Ops and one Marketing Ops representative). It ships without consumer coordination, because consumers must ignore unknown fields and treat unknown enum values as unknown.
- **Major (breaking):** a rename, removal, or changed meaning (for example redefining "Customer"). This needs the same approvers plus affected consumers. The old and new versions are served in parallel (`/v1`, `/v2`, events carry `schemaVersion`) for an agreed deprecation window (proposed: 2 quarters).
- Changing a *definition* in the glossary is treated as a major change even if no field changes.

### 3.5 Extension area and promotion rule

Each record has `extensions: { "<source-namespace>": { ... } }`, for example `extensions["crm.salesforce"].rating`. Rules: unversioned, no guarantees, read-only for consumers, never used by core logic, and never written back to any vendor (vendor → PBC only). **Promotion rule:** a field moves into the canonical model when (a) a second consumer depends on it, or (b) it has the same meaning in more than one source system, and it gets a vendor-neutral name and definition through the minor-change process above.

## 4. Contracts

**APIs** (REST, canonical JSON only). Consumers: internal teams (support tooling, product, analytics, future billing).

| Endpoint | Purpose |
|---|---|
| `GET /v1/organizations/{id}`, `GET /v1/persons/{id}` | Read the current canonical record. |
| `GET /v1/persons?email=`, `GET /v1/organizations?domain=` | Look up by business keys. |
| `POST /v1/identity/resolve` | "Do we already know this person or org?" Returns a match, no match, or **ambiguous** with candidates. |
| `POST /v1/persons` | Register a new prospect (for example a product sign-up). The PBC decides which system it lands in. |
| `GET /v1/ops/records/{id or domain}/history` | Operator view: every inbound change, decision, and outbound write for a record. |
| `GET /v1/ops/summary` | Operator view: outbox, retries, dead letters, ambiguous matches, decision counts. |

**Operator dashboard:** a small **read-only** monitoring web app for the department PICs, built only on the `/ops` read endpoints, never on the vendors. It lets them look up a record's history ("why is this Contact different in HubSpot?") and see dead letters, ambiguous matches and rejected changes. v1 has a single read-only guest account. Actions that change state (replaying a dead letter, resolving an ambiguous match) are not in the dashboard: they are ops-API calls for the engineering on-call, so monitoring access can be given widely without granting write power. The brief puts UI out of scope, so this is a deliberate, minimal addition, justified by A9. The code slice also has a **Debugger** page for driving the demo (fake vendor edits, HubSpot rate-limit and outage switches, reset). It is test tooling, not part of the PBC or its contract, and is switched off in any real deployment.

**Events published** (the business vocabulary is the topic name):
`OrganizationLifecycleChanged`, `PersonLifecycleChanged`, `DealWon`, `DealLost`, `PersonIdentified`, `OrganizationsMerged`, `PersonsMerged`.

Envelope:
```json
{ "eventId": "uuid", "type": "OrganizationLifecycleChanged", "schemaVersion": "1.2",
  "subjectId": "urn:cil:org:…", "subjectVersion": 17, "occurredAt": "…",
  "causationId": "chg_… (opaque id of the inbound change; the audit log maps it to the vendor record)",
  "data": { "from": "Opportunity", "to": "Customer", "reason": "DealWon", "dealId": "urn:cil:deal:…" } }
```

**Delivery semantics:** at-least-once. Ordered per `subjectId` (partitioned by subject), not globally. Consumers deduplicate on `eventId` and can ignore anything with a `subjectVersion` lower than one they already processed.

**Events consumed:** vendor change notifications (Salesforce change events, HubSpot webhooks **[verify A1]**) are consumed **only by adapters** and are not part of the public contract.

**Vendor-blind consumer, worked example:** a Support team wants to flag customers. It subscribes to `OrganizationLifecycleChanged`, filters `to == "Customer"`, and calls `GET /organizations/{id}` for details. Nothing in that flow names Salesforce or HubSpot. If Sales moved to another CRM, Support would change nothing.

## 5. Data it owns

**Stores:**
- **Identity cross-reference:** canonical id ↔ (system, native id), with the match rule and confidence that created it, and merge history.
- **Sync state:** per record and system, the last processed source version and a hash of the last written values (to detect echo and drift).
- **Processed-message ledger:** idempotency keys of handled inbound changes and outbound commands.
- **Outbox:** events and vendor writes committed together with the state change, then dispatched.
- **Audit log:** every decision (applied, rejected by ownership, conflict, mapping gap), queryable per record.
- **Dead-letter store:** messages that failed after retries, with the error and payload, replayable.
- **Read projection:** the latest canonical Organization and Person, used to serve the API. *Not authoritative*, and rebuildable from the vendors.

**Deliberately does not store:** activity history, email content, notes and attachments, full deal line items, marketing engagement data, or any field not in the canonical model or an extension. Less data means a smaller PII footprint and a narrower blast radius.

## 6. Failure and operations

**Guarantees I promise:**
- At-least-once processing of every detected change, with **idempotent effects** (applying the same change twice leaves the same result).
- Per-entity ordering. Out-of-order or stale changes are detected by source version and dropped, with an audit entry.
- No silent drop: every change ends as applied, rejected (with reason), or dead-lettered (with alert).
- Drift is detected by a periodic reconciliation, even when a notification was never delivered **[verify A4]**.

**Guarantees I don't promise:** exactly-once delivery, global ordering across entities, real-time sync (target: p95 under 5 minutes, to be validated), or transactions across both vendors.

**Mechanisms:**
- **Idempotency:** inbound key = `(system, native id, source version)`. Outbound writes are "set field to value" (not "increment" or "append"), and the PBC skips a write when the target already holds that value. Duplicate deliveries are no-ops.
- **Ordering:** one worker per subject at a time (partition by canonical id). Until a vendor record is linked to a canonical id, its subject is `(system, native id)`. Identity resolution is serialised per matching key (normalised email or domain), enforced by a unique constraint in the cross-reference store, so two near-simultaneous events for the same new Person cannot create two records. Different entities proceed in parallel.
- **Retries:** exponential backoff with jitter for 429, 5xx, and timeouts, honouring `Retry-After`. 4xx validation errors are not retried; they go straight to dead letter. After N attempts (proposed 8, about 1 hour), the message is dead-lettered.
- **Rate limits:** a token bucket per vendor, sized below the published limits **[verify A5]**. Reconciliation and backfill use a lower-priority lane so they can't starve live sync. Batch APIs are preferred where available.
- **Partial failure:** a flow like closed-won touches several records. Each step is idempotent and recorded in the outbox, so a retry re-runs the flow and completed steps become no-ops. There is no distributed transaction.
- **Echo suppression:** when the PBC writes to HubSpot, HubSpot will notify the PBC of that change. The sync-state hash recognises it as the PBC's own write and ignores it.
- **Replay:** dead letters can be replayed singly or in bulk after a fix. Reconciliation for a time window or a record can be triggered on demand.
- **Identity matching (deterministic):** Person by normalised email. Organization by normalised primary domain, excluding free-mail domains **[verify A6]**. Zero matches creates a new record. Exactly one match links it. **More than one match never auto-merges:** the record is parked as `AmbiguousMatch` in a review queue and an alert is raised.

**How an operator learns something is wrong** (in the operator web app, section 4): dashboards and alerts for dead-letter depth, sync lag, reconciliation drift count, conflict rate, ambiguous-match queue size, and vendor 429 rate. To answer "why is this Contact different in HubSpot?", the operator opens `/ops/records/{id}/history` and sees each change, its source, the ownership decision, and any rejection or failure, without reading code.

## 7. PBC versus the alternatives

| Option | Gain | Lose |
|---|---|---|
| **(a) Fix the point-to-point script** | Cheapest, fastest, no new runtime. | Doesn't fix "every team builds its own connection". No shared vocabulary. Ownership rules stay implicit in code. |
| **(b) iPaaS (MuleSoft, Workato)** | Pre-built connectors, managed retries, quick to start, vendor knowledge built in. | Logic spread across visual flows is hard to test and review. Licence cost scales with volume. Canonical model and identity store still have to be built somewhere. Lock-in. |
| **(c) Fine-grained microservices** | Independent scaling and deployment. | Splits one business capability across many services that share data (identity, lifecycle), which means more coordination and more failure modes for a small team. |
| **PBC (recommended)** | One owner, one vocabulary, one contract for every consumer. Ownership and conflict rules are explicit and testable. Vendors can be swapped behind adapters. | More upfront design and governance. A team must own it long-term. Risk of becoming a bottleneck for schema changes. |

**Recommendation:** build it as a PBC, internally a modular monolith (adapters, core, contracts), not microservices. The PBC is about the boundary and the contract, not the deployment unit. Using an iPaaS *inside* the PBC as the transport for the vendor adapters is compatible with this, and worth evaluating.

**What would change my mind:** if only one or two consumers will ever exist and no new systems are planned, (a) with explicit ownership config is enough. If the company already has a strong iPaaS team and licence, (b) for the adapter layer would win on speed.

## 8. Evolution

**Adding a billing system:** write a third adapter. Billing brings new concepts: *Subscription*/*Agreement* and *Invoice*. These are added to the canonical model under business names (`Agreement { organizationId, status: Active | Ended, startedAt, endedAt }`), not the billing vendor's names, through the minor-version process. Billing becomes the owner of `Agreement` and of `hasPurchased`. The *definition* of Customer does not change; its *evidence* improves from "has a Won Deal" to "has an active Agreement". That is a minor change, approved by the schema owners. Core logic, existing events, and existing consumers stay the same. Consumers simply start seeing more accurate `Customer` transitions.

**What breaks first at 100× volume:**
1. **Vendor API limits.** This is almost certainly first. Mitigation: batch APIs, bulk export for reconciliation, change notifications instead of polling, and fewer writes thanks to "skip if unchanged".
2. **Reconciliation cost.** Full diffs become too slow. Move to incremental reconciliation by modified-since windows.
3. **Hot partitions.** One very large Organization with thousands of Persons serialises on one worker. Partition Persons by their own id and derive Organization lifecycle asynchronously.
4. **Ambiguous-match review queue.** Human review doesn't scale 100×. It needs better rules, or a probabilistic matcher with a confidence threshold, kept behind the same resolve API.

## 9. Key assumptions

The three assumptions the design leans on most, and where it would hurt most if they're wrong. The full list is in [DESIGN_ASSUMPTIONS.md](DESIGN_ASSUMPTIONS.md).

1. **Both vendors emit change events, and missed ones can be caught by a "changed since" query (A1, A4).** Risky because the "no silent drop" promise depends on it. Without it the PBC falls back to polling, with more lag and API cost.
2. **Both vendors support partial updates (A2).** Risky because owner-only write-back and conflict restore rely on changing one field without touching others. Without it every write risks overwriting someone else's edit.
3. **Email and web domain are good-enough matching keys (A6).** Risky because wrong matches merge different customers, and misses create the duplicates this PBC is meant to fix. Needs a check against real data.

## 10. Code slice (built)

**Flow: closed-won.** An Opportunity moves to Closed Won in Salesforce. The PBC derives `Customer` for the Organization, writes it to the matching HubSpot company, and publishes `OrganizationLifecycleChanged` and `DealWon`. Chosen because it exercises the core decisions of this design (PBC-owned derived lifecycle, one-way deal ownership, idempotent writes, retry on 429) with the fewest vendor details to guess. The slice also covers the HubSpot conflict paths (a manual lifecycle edit is overridden; an Industry edit is rejected by ownership) and the ambiguous match.

What was built, stubbed and cut, how to run it, and the test list are in [README.md](README.md).
