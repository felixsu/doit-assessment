-- Data the PBC owns (DESIGN.md section 5). Vendor ids appear only in xref, sync_state,
-- processed_message and the audit/ambiguous tables, never in the canonical projection.

-- Read projection of canonical Organizations. Not authoritative; rebuildable from the vendors.
create table organization (
    id              text primary key,
    display_name    text        not null,
    primary_domain  text unique,             -- matching key; unique so two events cannot create two records
    industry        text,
    lifecycle_stage text        not null,
    has_purchased   boolean     not null default false,
    extensions      jsonb       not null default '{}',
    version         bigint      not null default 1,
    updated_at      timestamptz not null
);

create table deal (
    id              text primary key,
    organization_id text        not null references organization (id),
    stage           text        not null,
    outcome         text        not null,
    extensions      jsonb       not null default '{}',
    updated_at      timestamptz not null
);
create index deal_org_idx on deal (organization_id);

-- Identity cross-reference: canonical id <-> (system role, native id).
create table xref (
    system_role  text        not null,
    native_id    text        not null,
    canonical_id text        not null,
    system_name  text        not null,
    match_rule   text        not null,       -- how the link was made: created, domain-match, ...
    created_at   timestamptz not null,
    primary key (system_role, native_id)
);
create index xref_canonical_idx on xref (canonical_id);

-- Idempotency ledger of handled inbound changes.
create table processed_message (
    system_role    text        not null,
    native_id      text        not null,
    source_version text        not null,
    processed_at   timestamptz not null,
    primary key (system_role, native_id, source_version)
);

-- Per vendor record: last processed source version (stale detection) and the values the PBC
-- last wrote (echo detection and "skip if unchanged").
create table sync_state (
    system_role         text        not null,
    native_id           text        not null,
    last_source_order   bigint,
    last_written        jsonb       not null default '{}',
    updated_at          timestamptz not null,
    primary key (system_role, native_id)
);

-- Transactional outbox: vendor writes and events, committed with the state change.
create table outbox (
    id              bigserial primary key,
    kind            text        not null,    -- VENDOR_WRITE | EVENT
    subject_id      text        not null,
    target_role     text,                    -- for VENDOR_WRITE
    payload         jsonb       not null,
    causation_id    text,
    status          text        not null,    -- PENDING | DONE | DEAD
    attempts        int         not null default 0,
    next_attempt_at timestamptz not null,
    last_error      text,
    created_at      timestamptz not null,
    updated_at      timestamptz not null
);
create index outbox_due_idx on outbox (status, next_attempt_at);

-- Stand-in for the event broker topic.
create table published_event (
    event_id        uuid primary key,
    type            text        not null,
    subject_id      text        not null,
    subject_version bigint      not null,
    envelope        jsonb       not null,
    published_at    timestamptz not null
);
create index published_event_subject_idx on published_event (subject_id);

-- Every decision, queryable per record.
create table audit_log (
    id           bigserial primary key,
    subject_id   text,
    system_role  text,
    native_id    text,
    action       text        not null,
    detail       jsonb       not null default '{}',
    causation_id text,
    created_at   timestamptz not null
);
create index audit_subject_idx on audit_log (subject_id);
create index audit_native_idx on audit_log (system_role, native_id);

create table dead_letter (
    id          bigserial primary key,
    outbox_id   bigint      not null references outbox (id),
    subject_id  text        not null,
    target_role text,
    payload     jsonb       not null,
    error       text        not null,
    attempts    int         not null,
    created_at  timestamptz not null,
    replayed_at timestamptz
);

create table ambiguous_match (
    id            bigserial primary key,
    subject_id    text,
    source_role   text        not null,
    source_id     text        not null,
    target_role   text        not null,
    match_key     text        not null,
    candidate_ids jsonb       not null,
    status        text        not null,      -- OPEN | RESOLVED
    created_at    timestamptz not null
);
