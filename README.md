# Customer Identity & Lifecycle: a PBC between Salesforce and HubSpot

This repo holds the design ([DESIGN.md](DESIGN.md) and [DESIGN_ASSUMPTIONS.md](DESIGN_ASSUMPTIONS.md)) and a runnable slice of it. In the slice, a deal is won in Salesforce, the PBC derives `Customer` and writes it to the matching HubSpot company, and it publishes business events. Both vendors are fakes.

## Run it

You need Java 21, Maven and a running Docker.

```bash
mvn test                      # 69 tests, under a minute; Testcontainers starts Postgres (first run pulls the image)
docker compose up -d          # Postgres plus fake Salesforce (:3001) and HubSpot (:3002) on Mockoon
mvn spring-boot:run           # the PBC on :8080 (use PORT=8088 mvn spring-boot:run if 8080 is busy)
```

Internal triggers simulate a person editing a record in the vendor's UI, followed by the vendor's change event:

```bash
B=localhost:8080; H='Content-Type: application/json'
# 1. Closed-won. HubSpot's first write answers 429 + Retry-After: 2; the PBC retries, then the company becomes "customer"
curl -XPOST $B/internal/simulate/salesforce/opportunity-stage -H "$H" -d '{"opportunityId":"006ACME00000001","stageName":"Closed Won"}'
curl -s localhost:3002/crm/v3/objects/companies/1001          # lifecyclestage: customer, after about 2 s
# 2. Duplicate delivery: no second write, no second event
curl -XPOST $B/internal/simulate/salesforce/redeliver-last
# 3. Conflict: a marketer sets lifecycle to "lead"; the derived value is restored and the conflict audited
curl -XPOST $B/internal/simulate/hubspot/company-edit -H "$H" -d '{"companyId":"1001","property":"lifecyclestage","value":"lead"}'
# 4. Ownership: Industry edited in HubSpot is rejected (Sales owns it) and restored
curl -XPOST $B/internal/simulate/hubspot/company-edit -H "$H" -d '{"companyId":"1001","property":"industry","value":"RETAIL"}'
# 5. Ambiguous match: two HubSpot companies share initech.com, so the deal is parked and nothing is written
curl -XPOST $B/internal/simulate/salesforce/opportunity-stage -H "$H" -d '{"opportunityId":"006INITECH00001","stageName":"Closed Won"}'
# 6. Unknown stage: maps to Unmapped, outcome taken from the flags, mapping gap audited
curl -XPOST $B/internal/simulate/salesforce/opportunity-stage -H "$H" -d '{"opportunityId":"006GLOBEX000001","stageName":"Verbal Commit","isClosed":false,"isWon":false}'
```

**Operator dashboard:** open `http://localhost:8080` and log in as `guest` / `guest`. It is read-only, with three pages:
- **Overview:** health counts.
- **Record history:** look up by domain or id to answer "why is this record different in HubSpot?"
- **Problems:** dead letters, ambiguous matches and rejected edits.

Replaying a dead letter is an ops-API call for the on-call engineer, not a dashboard action: `POST /internal/ops/dead-letters/{id}/replay`. The consumer API is `GET /v1/organizations/{id}` and `GET /v1/organizations?domain=acme.com`. It returns the canonical model only.

## What I built

| Area | Where |
|---|---|
| Canonical schema, machine-readable | `schema/canonical/v1/canonical.schema.json`. Typed Java records and enums live in `canonical/`. A test keeps the two in step. |
| Common adapter interface | `port/VendorAdapter`. Adapters translate to and from canonical terms; core code sees vendors only as a `SystemRole` and an opaque id. |
| Two adapters | `adapter/salesforce` (REST plus CDC events) and `adapter/hubspot` (CRM v3 plus webhooks). They classify failures: 429 and Salesforce's 403 `REQUEST_LIMIT_EXCEEDED` as rate limits, 5xx and timeouts as transient, other 4xx as permanent. |
| Vendor-blind core | `core/`: lifecycle derivation, deterministic matching, ownership from `ownership.yml`, conflict handling. An ArchUnit test fails the build if core code imports an adapter. |
| Idempotency, ordering | A ledger keyed on (system, native id, source version), stale-version drop, row lock per organization, and "skip if the target already holds the value". |
| Outbox and retries | `dispatch/`: a transactional outbox, exponential backoff with jitter that honours `Retry-After`, a dead letter after 8 attempts, and replay. |
| Observability | An audit entry for every decision, the record timeline, the read-only dashboard, and opaque causation ids that keep vendor ids out of published events. |

**Tests:**
- **Mapping:** lossy cases and unknown enum values.
- **Core rules:** lifecycle derivation, matching and retry policy.
- **Error classification:** against in-process fake vendor HTTP servers.
- **Schema drift.**
- **Architecture:** the core never imports an adapter.
- **End to end on real Postgres:** happy path, duplicate delivery, stale event, echo guard, conflict, ownership rejection, 429 then success, outage leading to dead letter and replay, inbound rollback, ambiguous match, and guest access.

**Stubbed:**
- **Vendors:** faked with Mockoon for the demo and in-process HTTP fakes for tests.
- **Event broker:** a `published_event` table stands in for a topic.
- **Change feeds:** a Salesforce CDC subscription and HubSpot webhook signatures are simulated by the internal triggers.

**Cut for time:**
- Writing lifecycle to a Salesforce custom field.
- Person lifecycle, and Persons in the flow. Person exists in the schema and mappers only.
- `POST /v1/identity/resolve` and `POST /v1/persons`.
- Scheduled reconciliation.
- Merges.
- Auth beyond one guest account.
- Rate limiting before calls (the slice only reacts to 429s).
- Vendor calls inside the inbound transaction: identity lookup calls HubSpot inside it. A failure rolls back cleanly and is redelivered, but at volume this should move out of the transaction.

## The three riskiest assumptions

These are explained in DESIGN.md section 9.
1. **Both vendors emit change events, and missed ones can be caught with a "changed since" query (A1, A4).** The "no silent drop" promise depends on this.
2. **Both vendors support partial updates (A2).** Owner-only write-back and conflict restore depend on this.
3. **Email and domain are good-enough matching keys (A6).** Wrong matches merge different customers; misses create the duplicates the PBC exists to remove.

## Use of AI tools

I used Claude Code (Anthropic, Claude Opus 5.5) throughout. It reviewed and edited the design with me: it found internal inconsistencies and helped trim the canonical model. It also generated most of the code, the tests and the Mockoon environments from the design and the plan we agreed. I made the decisions on scope, stack, ownership rules and what to cut, and I can explain and defend every part.
