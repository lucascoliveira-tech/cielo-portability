create table authorizations (
    id                        uuid primary key,
    beneficiary_id            varchar(20)              not null,
    agreement_id              varchar(20)              not null,
    external_authorization_id varchar(100)             not null
        constraint uk_authorizations_external_id unique,
    created_at                timestamp with time zone not null,
    constraint uk_authorizations_beneficiary_agreement unique (beneficiary_id, agreement_id)
);
