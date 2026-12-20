create table beneficiaries (
    id                  varchar(20) primary key,
    simulation_scenario varchar(20) not null
        constraint ck_beneficiaries_scenario check (simulation_scenario in ('CONFIRM', 'REJECT', 'TIMEOUT'))
);

create table agreements (
    id             varchar(20) primary key,
    beneficiary_id varchar(20) not null references beneficiaries (id)
);

create table authorizations (
    id             uuid primary key,
    beneficiary_id varchar(20)              not null references beneficiaries (id),
    agreement_id   varchar(20)              not null references agreements (id),
    created_at     timestamp with time zone not null,
    constraint uk_authorizations_beneficiary_agreement unique (beneficiary_id, agreement_id)
);

-- beneficiary_id has no foreign key: requests for unknown beneficiaries are recorded as rejected operations.
create table portability_operations (
    protocol          uuid primary key,
    idempotency_key   varchar(100)             not null
        constraint uk_operations_idempotency_key unique,
    request_hash      varchar(64)              not null,
    beneficiary_id    varchar(20)              not null,
    assignee_creditor varchar(100)             not null,
    bank              varchar(10)              not null,
    branch            varchar(10)              not null,
    account_number    varchar(20)              not null,
    status            varchar(20)              not null
        constraint ck_operations_status check (status in ('PENDENTE', 'CONFIRMADA', 'REJEITADA')),
    rejection_reason  varchar(1000),
    created_at        timestamp with time zone not null,
    decide_at         timestamp with time zone,
    decided_at        timestamp with time zone,
    constraint ck_operations_pending_schedule check ((status = 'PENDENTE') = (decide_at is not null and decided_at is null)),
    constraint ck_operations_rejection_reason check ((status = 'REJEITADA') = (rejection_reason is not null))
);

create index ix_operations_pending_decide_at on portability_operations (decide_at) where status = 'PENDENTE';

-- reserved_by points to the single active (PENDENTE) operation holding the installment.
create table installments (
    id             varchar(20) primary key,
    agreement_id   varchar(20)    not null references agreements (id),
    amount         numeric(15, 2) not null constraint ck_installments_amount check (amount > 0),
    deduction_date date           not null,
    status         varchar(20)    not null
        constraint ck_installments_status check (status in ('ABERTA', 'DESCONTADA')),
    creditor       varchar(100)   not null,
    bank           varchar(10)    not null,
    branch         varchar(10)    not null,
    account_number varchar(20)    not null,
    reserved_by    uuid references portability_operations (protocol)
);

create index ix_installments_reserved_by on installments (reserved_by);
