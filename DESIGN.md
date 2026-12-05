# DESIGN: Customer Identity & Lifecycle (a PBC between Sales and Marketing)

Vendor details marked **[verify]** are assumptions, listed with how to check them in [DESIGN_ASSUMPTIONS.md](DESIGN_ASSUMPTIONS.md).

## 1. Capability definition

**Name:** Customer Identity & Lifecycle.

**What a business user would say:** "It keeps one answer to *who is this person or organization, and where are they in their relationship with us*. Sales and Marketing see the same answer in their own tools, and any team can ask for it without connecting to Salesforce or HubSpot."

**What it is not:**
- Not a CRM or marketing tool: it does not replace either system's UI, workflows or reporting.
- Not deal management: deals stay in the sales system; the PBC only uses their outcomes.
- Not a data warehouse or activity store (emails, calls, page views, campaigns).
- Not a consent centre: consent is passed on, never decided here.
- Out of scope for v1: Salesforce Lead objects, quotes, products and custom objects.

**Who owns and uses it:** the PBC engineering team runs it. RevOps owns the vocabulary and ownership rules and approves schema changes (3.4). Its users are one or two PICs per department (Sales Ops, Marketing Ops, RevOps) and the engineering on-call **[verify A9]**. Sales reps and marketers keep working in their own tools.

## 2. Boundaries and ownership

Ownership is **per field, not per record**: the owner is the team whose process creates the fact. "Last write wins" is not used.

| Entity / data | Source of truth | Why |
|---|---|---|
| **Organization**: name, domain, industry | HubSpot until the organization exists in Salesforce, then Salesforce for good. | Marketing finds organizations first; Sales owns them once they matter commercially. The PBC issues the canonical id. |
| **Person**: name | Salesforce if linked to an Organization Sales owns, otherwise HubSpot. | Same hand-over rule. |
| **Person**: email | The system that created the Person. A change is an identity event. | Email is a matching key; silent changes cause duplicates. |
| **Person**: consent | HubSpot | Legal and marketing process lives there. |
| **Deal**: stage, outcome | Salesforce, one-way | Deals are a sales process. Marketing gets outcome events. |
| **Lifecycle Stage** | **The PBC** (derived) | Computed from facts (qualification, open deal, won deal) and written to both tools. Fixes "lifecycle is wrong after closed-won". |
| Identity cross-references | The PBC | Only the PBC sees both systems. |

**Conflict resolution:**
1. **Owned field edited in the non-owner system:** the PBC does not pass it on. It restores the owner's value with a partial update **[verify A2]** and records a `FieldChangeRejected` audit entry (who, old and new value, reason). The restore causes another change event, which the echo guard ignores (section 6) **[verify A8]**.
2. **Owned field edited in the owner system:** applied to the other system. Stale updates are dropped by source version or modified time **[verify A3]**.
3. **Lifecycle Stage edited by hand:** treated as a request. If it disagrees with the facts, the derived value is restored and a conflict is raised for RevOps.
4. **Lifecycle moves forward only**, unless an explicit fact moves it back (for example all agreements ended).
5. **The ownership table is configuration**, so moving a field to another owner is a reviewed config change, not code.

## 3. Canonical schema and shared vocabulary

### 3.1 Glossary

| Term | Definition |
|---|---|
| **Person** | A human we can identify, at least by email. |
| **Organization** | A company or institution people belong to and that we might sell to. |
| **Deal** | A sales attempt with an Organization that ends in Won or Lost. |
| **Lifecycle Stage** | How far a Person or Organization has progressed with us, computed from facts. |
| **Prospect** | A Person or Organization nobody has qualified yet. |
| **Customer** | An Organization with a signed contract still in force. v1 evidence: a Won Deal. |

**Disputed words:**
- **"Lead":** a record type to Sales, a stage to Marketing. Not a canonical term: canonically a Person in stage *Prospect* or *Marketing Qualified*.
- **"Account":** the company record to Sales, a target-list entry or login to Marketing. Canonical term: **Organization**.
- **"Customer":** Sales means signed contract, Marketing means bought anything. Canonical **Customer** follows the contract; Marketing's meaning is the separate fact `hasPurchased`. RevOps decides disputes (3.4).
- **"Qualified":** two stages, **Marketing Qualified** (interest) and **Sales Qualified** (fit and intent). The bare word is not used.

### 3.2 Canonical model (v1)

Identifiers are PBC-issued (`urn:cil:org:<uuid>`). Vendor ids live only in the cross-reference store. A field is in v1 only if core logic uses it or it shows a rule this design depends on.

**Organization**

| Field | Type | Required | Description |
|---|---|---|---|
| `id` | OrganizationId | Yes | PBC-issued id. |
| `displayName` | string | Yes | Organization name. |
| `primaryDomain` | string | No | Main web domain, lower-case, no `www`. Matching key. |
| `industry` | Industry | No | Industry it operates in. |
| `lifecycleStage` | LifecycleStage | Yes | Relationship stage, derived by the PBC. |
| `hasPurchased` | boolean | Yes | Has bought anything. v1: true when a Won Deal exists. |
| `extensions` | map | No | Vendor data with no canonical meaning (3.5). |
| `version` | int | Yes | Increases on every change. |

**Person**

| Field | Type | Required | Description |
|---|---|---|---|
| `id` | PersonId | Yes | PBC-issued id. |
| `email` | string | Yes | Email address, normalised. Matching key. |
| `givenName` | string | No | First name. |
| `familyName` | string | No | Last name. |
| `organizationId` | OrganizationId | No | Organization the person belongs to (at most one). |
| `lifecycleStage` | LifecycleStage | Yes | Relationship stage, derived by the PBC. |
| `consent` | `{ marketingEmail: Granted \| Denied \| Unknown, updatedAt }` | No | Marketing email consent, owned by HubSpot. |
| `extensions` | map | No | Vendor data with no canonical meaning (3.5). |
| `version` | int | Yes | Increases on every change. |

**Deal** (read-only, owned by Salesforce)

| Field | Type | Required | Description |
|---|---|---|---|
| `id` | DealId | Yes | PBC-issued id. |
| `organizationId` | OrganizationId | Yes | Organization the deal is with. |
| `stage` | DealStage | Yes | Business-level stage. |
| `outcome` | `Open \| Won \| Lost` | Yes | Drives lifecycle derivation. |
| `extensions` | map | No | Vendor data, such as the raw value of an `Unmapped` stage. |

**Enumerations** (open: consumers treat unknown values as unknown):
- `LifecycleStage`: `Prospect`, `MarketingQualified`, `SalesQualified`, `Opportunity`, `Customer`, `FormerCustomer`, `Disqualified`. Forward order except the last two. `FormerCustomer` is set by an operator in v1.
- `DealStage`: `Discovery`, `Qualification`, `Proposal`, `Negotiation`, `ClosedWon`, `ClosedLost`, `Unmapped`.
- `Industry`: `Technology`, `FinancialServices`, `Healthcare`, `Manufacturing`, `Retail`, `Education`, `PublicSector`, `ProfessionalServices`, `Unmapped`. Owned by RevOps.
- `Unmapped` means a vendor value has no mapping yet; the raw value goes to `extensions`. `LifecycleStage` has none, because the PBC derives it.

**Lifecycle derivation for an Organization:** any Won Deal gives `Customer`; otherwise any Open Deal gives `Opportunity`; otherwise the highest stage of its Persons. When the last Open Deal is lost, a non-Customer falls back to `SalesQualified`. A Lost Deal never removes `Customer`.

### 3.3 Vendor mapping tables

Direction: `SF → C` reads from the vendor, `C → SF` writes to it, `both` reads from the owner and writes to the other side (section 2).

**Salesforce ↔ canonical**

| Canonical | Salesforce (assumed) | Direction | Notes |
|---|---|---|---|
| Organization.displayName | Account.Name | both | 1:1 |
| Organization.primaryDomain | Account.Website | SF → C | **Lossy**: URL normalised to one domain. |
| Organization.industry | Account.Industry | both | Picklist differs per org; unknown values become `Unmapped`. |
| Person.email | Contact.Email | both | 1:1 after normalisation |
| Person.givenName / familyName | Contact.FirstName / LastName | both | 1:1 |
| Person.organizationId | Contact.AccountId | both | Resolved through the cross-reference. |
| Deal.stage | Opportunity.StageName | SF → C | Configurable map per org; unknown stages become `Unmapped` with an alert. |
| Deal.outcome | Opportunity.IsClosed + IsWon | SF → C | Assumed more reliable than stage names **[verify A7]**. |
| LifecycleStage | custom field | C → SF | **Ambiguous**: no standard field assumed; the PBC owns one custom field. |

**HubSpot ↔ canonical**

| Canonical | HubSpot (assumed) | Direction | Notes |
|---|---|---|---|
| Organization.displayName | company.name | both | 1:1 |
| Organization.primaryDomain | company.domain | both | Auto-created companies are a duplicate risk **[verify A6]**. |
| Organization.industry | company.industry | both | **Lossy**: several vendor values map to one canonical value. Rejected and restored once Sales owns the Organization **[verify]**. |
| Person.email | contact.email | both | Assumed unique **[verify A6]**. |
| Person.givenName / familyName | contact.firstname / lastname | both | 1:1 |
| Person.consent | subscription properties | HS → C | **Lossy**: per-type consent folded into one flag; the rest goes to extensions. |
| LifecycleStage | lifecyclestage | C → HS | **Lossy**: `subscriber` and `lead` both become `Prospect`; `evangelist` becomes `Customer`; `FormerCustomer` is written as `other`. |
| Deal.stage | deal.dealstage | not synced | Deals stay in Salesforce. |

An unknown vendor value is never dropped or guessed: it becomes `Unmapped`, the raw value goes to `extensions`, and a `MappingGap` is raised.

### 3.4 Versioning and change policy

- Semver, published as JSON Schema (in this repo).
- **Minor** (new optional field or enum value): a short RFC approved by the schema owners (PBC tech lead, one Sales Ops and one Marketing Ops representative). No consumer coordination needed, since consumers ignore unknown fields and values.
- **Major** (rename, removal or changed meaning): also needs affected consumers. Old and new versions run in parallel (`/v1`, `/v2`, `schemaVersion` on events) for two quarters.
- Changing a glossary definition is a major change.

### 3.5 Extension area and promotion rule

Each record has `extensions: { "<namespace>": { ... } }`, for example `extensions["crm.salesforce"].rating`. Unversioned, read-only for consumers, never used by core logic, never written back to a vendor. A field is promoted to the canonical model, through the minor process, when a second consumer needs it or it means the same in more than one system.

## 4. Contracts

**APIs** (REST, canonical JSON only), for internal teams such as support, product, analytics and billing:

| Endpoint | Purpose |
|---|---|
| `GET /v1/organizations/{id}`, `GET /v1/persons/{id}` | Read a canonical record. |
| `GET /v1/persons?email=`, `GET /v1/organizations?domain=` | Look up by business key. |
| `POST /v1/identity/resolve` | Match, no match, or ambiguous with candidates. |
| `POST /v1/persons` | Register a new prospect; the PBC decides which system gets it. |
| `GET /v1/ops/records/{id or domain}/history` | Every change, decision and write for a record. |
| `GET /v1/ops/summary` | Outbox, retries, dead letters, ambiguous matches, decision counts. |

**Operator dashboard:** a read-only web app on the `/ops` endpoints, with one guest account, so monitoring can be shared widely **[verify A9]**. Replaying dead letters and resolving matches are ops-API calls for the engineering on-call. The code slice adds a **Debugger** page to drive the demo; it is test tooling, switched off in a real deployment.

**Events published:** `OrganizationLifecycleChanged`, `PersonLifecycleChanged`, `DealWon`, `DealLost`, `PersonIdentified`, `OrganizationsMerged`, `PersonsMerged`.

```json
{ "eventId": "uuid", "type": "OrganizationLifecycleChanged", "schemaVersion": "1.2",
  "subjectId": "urn:cil:org:…", "subjectVersion": 17, "occurredAt": "…",
  "causationId": "chg_…",
  "data": { "from": "Opportunity", "to": "Customer", "reason": "DealWon", "dealId": "urn:cil:deal:…" } }
```

**Delivery:** at-least-once, ordered per `subjectId`. Consumers deduplicate on `eventId` and skip lower `subjectVersion`s. `causationId` is an opaque id the audit log maps to the vendor change.

**Events consumed:** Salesforce change events and HubSpot webhooks **[verify A1]**, by adapters only; not part of the public contract.

**Vendor-blind consumer:** Support subscribes to `OrganizationLifecycleChanged`, filters `to == "Customer"`, and calls `GET /v1/organizations/{id}`. Nothing names Salesforce or HubSpot, so a CRM change needs no change in Support.

## 5. Data it owns

- **Identity cross-reference:** canonical id ↔ (system, native id), with the match rule and merge history.
- **Sync state:** last processed source version and last written values, per record and system.
- **Inbox:** raw vendor notifications, stored on receipt and processed in the background.
- **Processed-message ledger:** idempotency keys of handled changes.
- **Outbox:** events and vendor writes, committed with the state change.
- **Audit log:** every decision, queryable per record.
- **Dead letters:** inbound and outbound messages that failed after retries, with error and payload, replayable.
- **Read projection:** latest canonical records for the API; rebuildable, not authoritative.

**Not stored:** activity history, email content, notes, deal line items, engagement data, or any field outside the model and extensions. Less data, smaller PII footprint.

## 6. Failure and operations

**Promised:** at-least-once processing with idempotent effects; per-entity ordering, with stale changes dropped and audited; no silent drop (every change is applied, rejected with a reason, or dead-lettered with an alert); periodic reconciliation to catch missed notifications **[verify A4]**.

**Not promised:** exactly-once, global ordering, real-time sync (target p95 under 5 minutes), or transactions across vendors.

**Mechanisms:**
- **Inbox:** a vendor notification is stored in the inbox in one quick insert, then acknowledged (HTTP 200 for a webhook, replay position advanced for a change feed). A worker processes it in the background. The vendor's fast-response limit is never at risk **[verify]**, and a crash after the acknowledgement loses nothing.
- **Idempotency:** inbound key `(system, native id, source version)`. Writes set values and are skipped when the target already holds them.
- **Ordering:** one worker per canonical id; `(system, native id)` until linked. Identity resolution is serialised per matching key by a unique constraint, so one new Person cannot become two records.
- **Retries:** in both directions (processing inbox entries, writing to vendors), exponential backoff with jitter for 429, 5xx and timeouts, honouring `Retry-After`. Validation errors are not retried. Dead letter after 8 attempts.
- **Rate limits:** a token bucket per vendor below its limits **[verify A5]**, a lower-priority lane for reconciliation, batch APIs where available.
- **Partial failure:** each step of a flow is idempotent and in the outbox, so a retry re-runs the flow and finished steps are no-ops. No distributed transaction.
- **Echo suppression:** changes caused by the PBC's own writes are recognised and ignored.
- **Replay:** dead letters singly or in bulk; reconciliation on demand for a record or time window.
- **Identity matching:** Person by normalised email, Organization by normalised domain (free-mail excluded) **[verify A6]**. No match creates, one match links, more than one is parked as `AmbiguousMatch` for review, never auto-merged.

**How an operator knows:** alerts and dashboard counts for dead letters, sync lag, drift, conflicts, ambiguous matches and vendor 429s. The record history answers "why is this different in HubSpot?" without reading code.

## 7. PBC versus the alternatives

| Option | Gain | Lose |
|---|---|---|
| **(a) Fix the point-to-point script** | Cheapest, no new runtime. | Every team still builds its own connection. No shared vocabulary; ownership stays implicit in code. |
| **(b) iPaaS (MuleSoft, Workato)** | Ready connectors, managed retries, fast start. | Visual flows are hard to test and review. Cost grows with volume. Canonical model and identity store still needed. Lock-in. |
| **(c) Fine-grained microservices** | Independent scaling and deployment. | One capability split across services sharing data, so more coordination and failure modes for a small team. |
| **PBC (recommended)** | One owner, vocabulary and contract. Explicit, testable ownership rules. Vendors swappable behind adapters. | More upfront design and governance; needs a long-term owner; can bottleneck schema changes. |

**Recommendation:** a PBC built as a modular monolith (adapters, core, contracts). An iPaaS could still be the transport inside the adapters.

**What would change my mind:** with only one or two consumers and no new systems, (a) with explicit ownership config is enough. With a strong existing iPaaS team and licence, (b) wins for the adapter layer.

## 8. Evolution

**Adding billing:** a third adapter, an extension rather than a rewrite. Its concepts enter the model under business names, for example `Agreement { organizationId, status: Active | Ended, startedAt, endedAt }`, through the minor process. Billing owns `Agreement` and `hasPurchased`. The definition of Customer stays; its evidence improves from "Won Deal" to "active Agreement".

- **Unchanged:** the Salesforce and HubSpot adapters, the public API and existing events (new events such as `AgreementEnded` are additive), and the plumbing keyed by system and native id (cross-reference, ledger, outbox, retries, dead letters, audit, dashboard).
- **Changes in the core:**
  - A new system role, and adapters declare what they accept, since billing is likely read-only.
  - A port for agreements and a new change type.
  - The lifecycle rule: `Customer` from an active Agreement, and `FormerCustomer` set automatically when all agreements end.
- **Open questions for RevOps:** what a Won Deal means before its Agreement appears in billing, and how billing customers are matched, since billing may key on billing email or tax id rather than web domain.

**What breaks first at 100× volume:**
1. **Vendor API limits.** Use batch APIs, bulk export for reconciliation, and skip unchanged writes.
2. **Reconciliation cost.** Move to incremental, modified-since windows.
3. **Hot partitions.** A huge Organization serialises its Persons; partition Persons by their own id.
4. **Ambiguous-match review.** Needs better rules or a probabilistic matcher behind the same resolve API.

## 9. Key assumptions

The full list is in [DESIGN_ASSUMPTIONS.md](DESIGN_ASSUMPTIONS.md).

1. **Both vendors emit change events, and missed ones can be found with a "changed since" query (A1, A4).** "No silent drop" depends on it; otherwise the PBC polls, with more lag and cost.
2. **Both vendors support partial updates (A2).** Restoring one field without touching others depends on it.
3. **Email and domain are good-enough matching keys (A6).** Wrong matches merge customers; misses create duplicates. Needs a check against real data.
