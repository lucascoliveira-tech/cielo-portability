create table portability_operations (
    id                  uuid primary key,
    idempotency_key     varchar(100)             not null
        constraint uk_operations_idempotency_key unique,
    request_hash        varchar(64)              not null,
    beneficiary_id      varchar(20)              not null,
    assignee_creditor   varchar(100)             not null,
    bank                varchar(3)               not null,
    branch              varchar(10)              not null,
    account_number      varchar(20)              not null,
    status              varchar(20)              not null
        constraint ck_operations_status check (status in ('REQUESTED', 'PENDING', 'CONFIRMED', 'REJECTED')),
    protocol            varchar(100)
        constraint uk_operations_protocol unique,
    submission_attempts integer                  not null
        constraint ck_operations_attempts check (submission_attempts >= 0),
    next_attempt_at     timestamp with time zone,
    last_failure        varchar(30),
    created_at          timestamp with time zone not null,
    updated_at          timestamp with time zone not null,
    version             bigint                   not null,
    -- Only a Central acceptance assigns a protocol; a rejection is never fabricated locally.
    constraint ck_operations_protocol check ((status = 'REQUESTED') = (protocol is null))
);

create index ix_operations_due on portability_operations (next_attempt_at) where status in ('REQUESTED', 'PENDING');

-- Snapshot of each selected installment at request time.
create table operation_installments (
    id                      uuid primary key,
    operation_id            uuid           not null references portability_operations (id),
    installment_id          varchar(20)    not null,
    agreement_id            varchar(20)    not null,
    amount                  numeric(15, 2) not null,
    deduction_date          date           not null,
    original_creditor       varchar(100)   not null,
    original_bank           varchar(10)    not null,
    original_branch         varchar(10)    not null,
    original_account_number varchar(20)    not null,
    active                  boolean        not null,
    constraint uk_operation_installments_operation_installment unique (operation_id, installment_id)
);

-- An installment can belong to at most one active (REQUESTED or PENDING) operation.
create unique index uk_operation_installments_active on operation_installments (installment_id) where active;

create table operation_events (
    id              uuid primary key,
    operation_id    uuid                     not null references portability_operations (id),
    type            varchar(30)              not null
        constraint ck_operation_events_type check (type in ('REQUESTED', 'SUBMITTED', 'INTEGRATION_FAILURE')),
    previous_status varchar(20),
    current_status  varchar(20)              not null,
    details         varchar(500),
    created_at      timestamp with time zone not null
);

create index ix_operation_events_operation on operation_events (operation_id, created_at);
