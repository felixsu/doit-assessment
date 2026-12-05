# Customer Identity & Lifecycle: a PBC between Salesforce and HubSpot

This repo holds the design ([DESIGN.md](DESIGN.md) and [DESIGN_ASSUMPTIONS.md](DESIGN_ASSUMPTIONS.md)) and a runnable slice of it. In the slice, a deal is won in Salesforce, the PBC derives `Customer` and writes it to the matching HubSpot company, and it publishes business events. Both vendors are fakes.

## Run it

**One command, Docker only.** This starts the PBC, Postgres and the fake Salesforce and HubSpot APIs (on Mockoon), waits until the PBC answers, then prints the dashboard URL and the login:

```bash
./run.sh          # build and start from a clean state (first run takes a few minutes)
./run.sh reset    # back to the seeded demo without restarting
./run.sh logs     # follow the PBC's logs
./run.sh stop     # stop and remove everything
```

Defaults are the PBC on `:8080`, Salesforce on `:3001` and HubSpot on `:3002`. If a port is busy, `run.sh` takes the next free one and prints what it chose. To pin ports, set `CIL_PORT`, `CIL_SALESFORCE_PORT` or `CIL_HUBSPOT_PORT`. Running `docker compose up -d --build` does the same as `run.sh` without the helper.

**Tests and local development** need Java 21 and Maven:

```bash
mvn test                                                      # 103 tests, under a minute; Testcontainers starts Postgres
docker compose up -d postgres mockoon-salesforce mockoon-hubspot && mvn spring-boot:run   # PBC outside Docker
```

**Debugger** (`/debug`, same login). This is test tooling, not part of the PBC. It lets you:
- play a sales rep changing an Opportunity stage in Salesforce, or a marketer editing a HubSpot company; each sends the vendor's change notification to the PBC, and the page shows what the PBC decided
- redeliver the last notification, to see duplicates ignored
- switch HubSpot faults on and off: a **rate limit** (every PBC write answers 429 with `Retry-After: 2`; people editing in HubSpot are not limited) and an **outage** (every write answers 502); then replay the dead letters they cause
- **Reset everything**: empty the PBC's tables and put both fake vendors back to their seed data

It is switched off, together with the curl triggers below, by `CIL_DEMO_ENABLED=false`.

The same triggers work from curl. Each simulates a person editing a record in the vendor's UI, followed by the vendor's change event. If `run.sh` chose other ports, use those:

```bash
B=localhost:8080; H='Content-Type: application/json'
# 1. Closed-won. HubSpot's first write after start or reset answers 429 + Retry-After: 2; the PBC retries, then the company becomes "customer"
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
# 7. Faults: HubSpot rate-limits the PBC (429 + Retry-After) or is down (502) until switched off; reset puts everything back
curl -XPOST "$B/internal/demo/hubspot-rate-limit?on=true"
curl -XPOST "$B/internal/demo/hubspot-outage?on=true"
curl -XPOST $B/internal/demo/reset
```

**Operator dashboard:** open the URL `run.sh` printed (default `http://localhost:8080`) and log in as `guest` / `guest`. Its three operator pages are read-only:
- **Overview:** health counts.
- **Record history:** look up by domain or id to answer "why is this record different in HubSpot?"
- **Problems:** dead letters, ambiguous matches and rejected edits.

In the design, replaying a dead letter is an ops-API call for the on-call engineer, not a dashboard action (the Debugger's Replay button is demo convenience): `POST /internal/ops/dead-letters/{id}/replay`. The consumer API is `GET /v1/organizations/{id}` and `GET /v1/organizations?domain=acme.com`. It returns the canonical model only.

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
- **End to end on real Postgres:** happy path, duplicate delivery, stale event, echo guard, conflict, ownership rejection, 429 then success, outage leading to dead letter and replay, inbound rollback, ambiguous match, guest access, and the Debugger's form actions (with CSRF) and reset.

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
- The inbound inbox (DESIGN.md section 6). The slice processes a vendor notification inside the request and answers only after it is committed. A failure rolls back and answers 503 or 500, so the vendor redelivers, and nothing is half-applied. The costs: the vendor waits for the logic, including vendor calls such as the identity lookup in HubSpot; a change that always fails is retried by the vendor until it gives up, not dead-lettered; and dead letters cover outbound writes only.

## The three riskiest assumptions

These are explained in DESIGN.md section 9.
1. **Both vendors emit change events, and missed ones can be caught with a "changed since" query (A1, A4).** The "no silent drop" promise depends on this.
2. **Both vendors support partial updates (A2).** Owner-only write-back and conflict restore depend on this.
3. **Email and domain are good-enough matching keys (A6).** Wrong matches merge different customers; misses create the duplicates the PBC exists to remove.

## Use of AI tools

I used Gemini and Claude.

I used Gemini as a discussion partner about the assignment. I asked it to clarify my understanding until I felt I grasped the intent and key points of the assignment.

Then I started on DESIGN.md. I used Claude to write it from my prompts, because I didn't want Claude to present me as an expert in Salesforce and HubSpot: I needed the AI to build it to the requirements. I revised the design several times until it matched what I wanted.

After that, I moved on to the code. Here I used Claude Code in agent mode, so it wrote most of the code for me. I chose Java with Spring Boot because it is the language I'm confident with. To mock the Salesforce and HubSpot endpoints I used Mockoon, because I used it at my previous company.

I asked Claude to make the application run with only Docker Compose, and to add a debugger, so it is easy for me to demo later.
