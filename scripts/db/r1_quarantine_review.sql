-- R1 quarantine review — READ-ONLY. Run in pgAdmin after the R1 migrations.
-- Each OPEN row is a record that could not be given a company with certainty.
-- Decide per row, then record the decision (these DO change data):
--   SELECT app.resolve_quarantine(<id>, NULL, '<your name>', '<why>');              -- accept the single suggestion
--   SELECT app.resolve_quarantine(<id>, '<company uuid>', '<your name>', '<why>');  -- choose the company
-- Children (stations, payments' reconciliation entries, ...) follow their parent automatically.
-- Company ids: SELECT id, code, name FROM companies;

-- 1. Summary
SELECT source_table, reason, count(*) AS open_rows,
       count(*) FILTER (WHERE array_length(candidate_tenant_ids, 1) = 1) AS one_suggestion
FROM _tenant_quarantine WHERE status = 'OPEN'
GROUP BY 1, 2 ORDER BY 1, 2;

-- 2. Rows with a single suggestion (quick wins: check, then accept)
SELECT q.id, q.source_table, q.source_pk, q.reason, q.legacy_company_id,
       app.company_code_for_id(q.candidate_tenant_ids[1]) AS suggested_company, q.note
FROM _tenant_quarantine q
WHERE q.status = 'OPEN' AND array_length(q.candidate_tenant_ids, 1) = 1
ORDER BY q.source_table, q.id;

-- 3. Money first: hotspot payments and ledger postings without a company
SELECT q.id AS quarantine_id, tp.id, tp.datecreated, tp.amount, tp.status, tp.issuccessfull,
       tp.mpesa_receipt, tp.customer_number, tp.checkout_request_id
FROM _tenant_quarantine q JOIN trigger_payments tp ON tp.id::text = q.source_pk
WHERE q.status = 'OPEN' AND q.source_table = 'trigger_payments'
ORDER BY tp.issuccessfull DESC, tp.datecreated;

SELECT q.id AS quarantine_id, ap.id, ap.occurred_at, ap.account_code, ap.amount, ap.source_type, ap.source_id, ap.memo
FROM _tenant_quarantine q JOIN account_postings ap ON ap.id::text = q.source_pk
WHERE q.status = 'OPEN' AND q.source_table = 'account_postings'
ORDER BY ap.occurred_at;

-- 4. People and network records without a company
SELECT q.id AS quarantine_id, u.idxno, u.username, u.full_name, u.role, u.email, u.phone_number, u.company_id
FROM _tenant_quarantine q JOIN users u ON u.idxno::text = q.source_pk
WHERE q.status = 'OPEN' AND q.source_table = 'users' ORDER BY u.role, u.username;

SELECT q.id AS quarantine_id, r.idxno, r.name, r.ip_address, r.status, r.station_idxno
FROM _tenant_quarantine q JOIN network_routers r ON r.idxno::text = q.source_pk
WHERE q.status = 'OPEN' AND q.source_table = 'network_routers' ORDER BY r.idxno;

SELECT q.id AS quarantine_id, p.pool_id, p.pool_name, p.subnet, p.service_type
FROM _tenant_quarantine q JOIN network_ip_pool p ON p.pool_id::text = q.source_pk
WHERE q.status = 'OPEN' AND q.source_table = 'network_ip_pool';

-- 5. Parent/child disagreements: need an explicit decision (never accept blindly)
SELECT q.source_table, q.reason, q.note,
       (SELECT string_agg(app.company_code_for_id(x), ' vs ') FROM unnest(q.candidate_tenant_ids) x) AS companies,
       count(*) AS rows
FROM _tenant_quarantine q
WHERE q.status = 'OPEN' AND q.reason = 'PARENT_MISMATCH'
GROUP BY 1, 2, 3, 4;

-- 6. Everything else still open
SELECT id, source_table, source_pk, reason, legacy_company_id, note
FROM _tenant_quarantine
WHERE status = 'OPEN' AND source_table NOT IN ('trigger_payments','account_postings','users','network_routers','network_ip_pool')
  AND reason <> 'PARENT_MISMATCH'
ORDER BY source_table, id;
