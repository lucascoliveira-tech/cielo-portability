-- Durable processing state for the scheduler (F05).
alter table portability_operations
    add column claim_token          uuid,
    add column claimed_until        timestamp with time zone,
    add column consecutive_failures integer not null default 0
        constraint ck_operations_consecutive_failures check (consecutive_failures >= 0),
    add column rejection_reason     varchar(1000),
    add column completed_at         timestamp with time zone,
    add constraint ck_operations_terminal
        check ((status in ('CONFIRMED', 'REJECTED')) = (completed_at is not null)),
    add constraint ck_operations_terminal_schedule
        check (status in ('REQUESTED', 'PENDING') or (next_attempt_at is null and claim_token is null)),
    add constraint ck_operations_rejection_reason
        check ((status = 'REJECTED') = (rejection_reason is not null));

alter table operation_events drop constraint ck_operation_events_type;
alter table operation_events add constraint ck_operation_events_type
    check (type in ('REQUESTED', 'SUBMITTED', 'INTEGRATION_FAILURE', 'CONFIRMED', 'REJECTED'));
