-- Strict chronological order for audit events, independent of clock resolution.
alter table operation_events add column sequence_number bigint generated always as identity;
alter table operation_events add constraint uk_operation_events_sequence unique (sequence_number);
drop index ix_operation_events_operation;
create index ix_operation_events_operation_sequence on operation_events (operation_id, sequence_number);

-- Audit records are append-only: updates, deletes and truncation are rejected by the database itself.
create function reject_operation_event_change() returns trigger
    language plpgsql as
$$
begin
    raise exception 'operation_events is append-only: % is not allowed', tg_op;
end;
$$;

create trigger operation_events_append_only
    before update or delete on operation_events
    for each row execute function reject_operation_event_change();

create trigger operation_events_no_truncate
    before truncate on operation_events
    for each statement execute function reject_operation_event_change();
