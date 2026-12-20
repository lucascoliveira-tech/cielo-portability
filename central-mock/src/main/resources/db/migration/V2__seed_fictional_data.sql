-- Fictional data only. Bank codes 901/902 are not assigned to real institutions in this simulation.
insert into beneficiaries (id, simulation_scenario) values
    ('BEN-001', 'CONFIRM'),
    ('BEN-002', 'REJECT'),
    ('BEN-003', 'TIMEOUT');

insert into agreements (id, beneficiary_id) values
    ('CONV-001', 'BEN-001'),
    ('CONV-002', 'BEN-001'),
    ('CONV-003', 'BEN-002'),
    ('CONV-004', 'BEN-003');

insert into installments (id, agreement_id, amount, deduction_date, status, creditor, bank, branch, account_number) values
    ('PAR-0101', 'CONV-001', 350.00, '2026-06-05', 'DESCONTADA', 'Banco Alfa (ficticio)', '901', '0001', '10001-1'),
    ('PAR-0102', 'CONV-001', 350.00, '2027-06-05', 'ABERTA',     'Banco Alfa (ficticio)', '901', '0001', '10001-1'),
    ('PAR-0103', 'CONV-001', 350.00, '2027-07-05', 'ABERTA',     'Banco Alfa (ficticio)', '901', '0001', '10001-1'),
    ('PAR-0104', 'CONV-001', 350.00, '2027-08-05', 'ABERTA',     'Banco Alfa (ficticio)', '901', '0001', '10001-1'),
    ('PAR-0201', 'CONV-002', 120.50, '2027-06-10', 'ABERTA',     'Banco Beta (ficticio)', '902', '0002', '20002-2'),
    ('PAR-0202', 'CONV-002', 120.50, '2027-07-10', 'ABERTA',     'Banco Beta (ficticio)', '902', '0002', '20002-2'),
    ('PAR-0301', 'CONV-003', 410.00, '2027-06-05', 'ABERTA',     'Banco Alfa (ficticio)', '901', '0001', '30003-3'),
    ('PAR-0302', 'CONV-003', 410.00, '2027-07-05', 'ABERTA',     'Banco Alfa (ficticio)', '901', '0001', '30003-3'),
    ('PAR-0401', 'CONV-004', 275.90, '2027-06-15', 'ABERTA',     'Banco Beta (ficticio)', '902', '0002', '40004-4'),
    ('PAR-0402', 'CONV-004', 275.90, '2027-07-15', 'ABERTA',     'Banco Beta (ficticio)', '902', '0002', '40004-4');
