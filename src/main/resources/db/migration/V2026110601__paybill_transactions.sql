-- =============================================================================
-- Paybill transactions register (owner decision 2026-11-06).
-- Additive and safe to run more than once.
--
-- One row per M-Pesa receipt paid into a paybill, from either source:
--   * C2B: Safaricom's confirmation, stored BEFORE we try to match it, so a payment with a
--     mistyped account number is never lost (until now it was only written to the log);
--   * Pull: the hourly Daraja statement, which adds what C2B missed (upsert by receipt).
-- Staff see the lines on the M-Pesa reconciliation screen, find them with the universal
-- search (receipt, account number, phone) and settle the ones that need review.
--
-- Who sees a line (row security, optional company):
--   * a line settled or recognised for a company belongs to that company;
--   * a line on a company's own (not shared) paybill that needs review belongs to that company;
--   * a line on a SHARED paybill that matches no account has no known owner: no company, so
--     system administrators only (showing it to every sharing company would show them each
--     other's payments). System fee payments have no company either.
--
-- Platform scope may read every row but, under row security, change none of a company's, and
-- a line often learns its company only after it is stored. All writes therefore go through the
-- functions below, which run with the rights of the migration's role (as the shared-paybill
-- rule does). The application decides what to write; the functions only store it.
--
-- Kept 90 days (app.paybill_transactions_purge, called nightly). A renewal it led to stays in
-- pppoe_payments for good.
-- =============================================================================

CREATE TABLE IF NOT EXISTS paybill_transactions (
    id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    receipt_no       varchar(40)   NOT NULL,
    short_code       varchar(20),
    amount           numeric(12,2),
    bill_ref         varchar(100),             -- the "Account Number" exactly as the payer typed it
    account_number   varchar(40),              -- the same, normalised (BDK0069)
    msisdn           varchar(128),             -- the payer as Safaricom sent it: plain, masked or hashed
    phone            varchar(20),              -- 2547..., only when Safaricom sent the number in plain
    first_name       varchar(100),
    paid_at          timestamp,                -- Nairobi time
    via_c2b          boolean       NOT NULL DEFAULT false,
    via_pull         boolean       NOT NULL DEFAULT false,
    outcome          varchar(20)   NOT NULL DEFAULT 'NEW',
    outcome_reason   varchar(40),
    handled_by       varchar(150),
    handled_at       timestamp,
    note             varchar(500),
    raw_payload      jsonb,
    tenant_id        uuid REFERENCES companies(id),
    created_at       timestamp     NOT NULL DEFAULT LOCALTIMESTAMP,
    updated_at       timestamp     NOT NULL DEFAULT LOCALTIMESTAMP,
    CONSTRAINT uq_paybill_transactions_receipt UNIQUE (receipt_no),
    CONSTRAINT chk_paybill_transactions_outcome
        CHECK (outcome IN ('NEW', 'RENEWED', 'RECORDED', 'PLATFORM_FEE', 'NEEDS_REVIEW', 'HANDLED'))
);

COMMENT ON TABLE paybill_transactions IS
    'Every paybill payment seen by C2B or the Daraja Pull, one row per receipt; kept 90 days. Written only through app.paybill_transaction_* functions.';
COMMENT ON COLUMN paybill_transactions.outcome IS
    'NEW stored, not decided yet; RENEWED renewed a PPPoE account; RECORDED already a payment in IBS (prompt); PLATFORM_FEE system fee; NEEDS_REVIEW left for staff (see outcome_reason); HANDLED settled by staff.';

CREATE INDEX IF NOT EXISTS idx_paybill_transactions_paid_at ON paybill_transactions (paid_at DESC);
CREATE INDEX IF NOT EXISTS idx_paybill_transactions_tenant ON paybill_transactions (tenant_id, paid_at DESC);
CREATE INDEX IF NOT EXISTS idx_paybill_transactions_account ON paybill_transactions (upper(account_number));
CREATE INDEX IF NOT EXISTS idx_paybill_transactions_phone ON paybill_transactions (phone);
CREATE INDEX IF NOT EXISTS idx_paybill_transactions_msisdn ON paybill_transactions (lower(msisdn));
CREATE INDEX IF NOT EXISTS idx_paybill_transactions_review ON paybill_transactions (created_at)
    WHERE outcome IN ('NEW', 'NEEDS_REVIEW');

CALL app.secure_optional_tenant_table('paybill_transactions');

-- Stores what Safaricom said about a receipt. A second sighting (C2B then Pull, or a repeated
-- confirmation) fills only what is still missing and marks the source; it never changes the
-- outcome. Returns the row's id.
CREATE OR REPLACE FUNCTION app.paybill_transaction_record(
    p_receipt text, p_short_code text, p_amount numeric, p_bill_ref text, p_account_number text,
    p_msisdn text, p_phone text, p_first_name text, p_paid_at timestamp, p_source text, p_raw jsonb)
RETURNS uuid
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, app, pg_temp AS $$
DECLARE
    row_id uuid;
BEGIN
    IF p_receipt IS NULL OR btrim(p_receipt) = '' THEN
        RAISE EXCEPTION 'paybill_transaction_record: receipt is required';
    END IF;
    INSERT INTO paybill_transactions AS t (receipt_no, short_code, amount, bill_ref, account_number, msisdn, phone,
                                           first_name, paid_at, via_c2b, via_pull, raw_payload)
    VALUES (left(upper(btrim(p_receipt)), 40), left(nullif(btrim(p_short_code), ''), 20), p_amount, left(p_bill_ref, 100),
            left(nullif(p_account_number, ''), 40), left(nullif(p_msisdn, ''), 128), nullif(p_phone, ''),
            left(nullif(p_first_name, ''), 100), p_paid_at, p_source = 'C2B', p_source = 'PULL', p_raw)
    ON CONFLICT (receipt_no) DO UPDATE SET
        short_code     = coalesce(t.short_code, excluded.short_code),
        amount         = coalesce(t.amount, excluded.amount),
        bill_ref       = coalesce(t.bill_ref, excluded.bill_ref),
        account_number = coalesce(t.account_number, excluded.account_number),
        msisdn         = coalesce(t.msisdn, excluded.msisdn),
        phone          = coalesce(t.phone, excluded.phone),
        first_name     = coalesce(t.first_name, excluded.first_name),
        paid_at        = coalesce(t.paid_at, excluded.paid_at),
        via_c2b        = t.via_c2b OR excluded.via_c2b,
        via_pull       = t.via_pull OR excluded.via_pull,
        raw_payload    = CASE WHEN excluded.via_c2b OR t.raw_payload IS NULL THEN excluded.raw_payload ELSE t.raw_payload END,
        updated_at     = LOCALTIMESTAMP
    RETURNING t.id INTO row_id;
    RETURN row_id;
END $$;

-- Sets what became of a receipt, and so which company sees it. Only a line still NEW or
-- NEEDS_REVIEW changes: a renewal, a recognised payment, a system fee or a staff decision is
-- final. p_account_number: the account staff assigned the line to, when it differs from what
-- the payer typed. Returns the outcome the row has afterwards (NULL when there is no such receipt).
CREATE OR REPLACE FUNCTION app.paybill_transaction_outcome(
    p_receipt text, p_outcome text, p_reason text, p_tenant uuid, p_actor text, p_note text,
    p_account_number text DEFAULT NULL)
RETURNS text
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, app, pg_temp AS $$
DECLARE
    result text;
BEGIN
    UPDATE paybill_transactions t
       SET outcome          = p_outcome,
           outcome_reason   = CASE WHEN p_outcome = 'NEEDS_REVIEW' THEN p_reason ELSE coalesce(p_reason, t.outcome_reason) END,
           tenant_id        = p_tenant,
           account_number   = coalesce(left(nullif(p_account_number, ''), 40), t.account_number),
           handled_by       = CASE WHEN p_actor IS NOT NULL THEN left(p_actor, 150) ELSE t.handled_by END,
           handled_at       = CASE WHEN p_actor IS NOT NULL THEN LOCALTIMESTAMP ELSE t.handled_at END,
           note             = coalesce(left(nullif(p_note, ''), 500), t.note),
           updated_at       = LOCALTIMESTAMP
     WHERE t.receipt_no = left(upper(btrim(p_receipt)), 40)
       AND t.outcome IN ('NEW', 'NEEDS_REVIEW');
    SELECT outcome INTO result FROM paybill_transactions WHERE receipt_no = left(upper(btrim(p_receipt)), 40);
    RETURN result;
END $$;

-- The company whose PPPoE account has this number, provided that company receives payments
-- on this short code (its own paybill or a shared one). NULL when none or more than one.
-- Reads across companies, which row security hides from a company-bound caller.
CREATE OR REPLACE FUNCTION app.paybill_account_owner(p_account_number text, p_short_code text)
RETURNS uuid
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public, app, pg_temp AS $$
    SELECT CASE WHEN count(*) = 1 THEN min(a.tenant_id::text)::uuid END
      FROM pppoe_accounts a
     WHERE upper(a.account_number) = upper(p_account_number)
       AND EXISTS (SELECT 1 FROM payment_accounts pa
                    WHERE pa.company_id = a.tenant_id AND pa.short_code = btrim(p_short_code) AND pa.is_active)
$$;

-- The one company that holds this short code on its own (active and not shared). NULL for a
-- shared paybill, or one no company holds: a line there that matches no account stays without
-- a company, for system administrators.
CREATE OR REPLACE FUNCTION app.paybill_sole_owner(p_short_code text)
RETURNS uuid
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public, app, pg_temp AS $$
    SELECT CASE WHEN count(*) = 1 AND NOT bool_or(pa.shared) THEN min(pa.company_id::text)::uuid END
      FROM payment_accounts pa
     WHERE pa.short_code = btrim(p_short_code) AND pa.is_active
$$;

-- Deletes lines older than p_days (by when they were stored), in one pass. Returns the count.
CREATE OR REPLACE FUNCTION app.paybill_transactions_purge(p_days int)
RETURNS int
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, app, pg_temp AS $$
DECLARE
    deleted int;
BEGIN
    DELETE FROM paybill_transactions WHERE created_at < LOCALTIMESTAMP - make_interval(days => greatest(p_days, 1));
    GET DIAGNOSTICS deleted = ROW_COUNT;
    RETURN deleted;
END $$;

REVOKE ALL ON FUNCTION app.paybill_transaction_record(text, text, numeric, text, text, text, text, text, timestamp, text, jsonb) FROM PUBLIC;
REVOKE ALL ON FUNCTION app.paybill_transaction_outcome(text, text, text, uuid, text, text, text) FROM PUBLIC;
REVOKE ALL ON FUNCTION app.paybill_account_owner(text, text) FROM PUBLIC;
REVOKE ALL ON FUNCTION app.paybill_sole_owner(text) FROM PUBLIC;
REVOKE ALL ON FUNCTION app.paybill_transactions_purge(int) FROM PUBLIC;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON paybill_transactions TO ibs_app;
        GRANT EXECUTE ON FUNCTION app.paybill_transaction_record(text, text, numeric, text, text, text, text, text, timestamp, text, jsonb) TO ibs_app;
        GRANT EXECUTE ON FUNCTION app.paybill_transaction_outcome(text, text, text, uuid, text, text, text) TO ibs_app;
        GRANT EXECUTE ON FUNCTION app.paybill_account_owner(text, text) TO ibs_app;
        GRANT EXECUTE ON FUNCTION app.paybill_sole_owner(text) TO ibs_app;
        GRANT EXECUTE ON FUNCTION app.paybill_transactions_purge(int) TO ibs_app;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_readonly_platform') THEN
        GRANT SELECT ON paybill_transactions TO ibs_readonly_platform;
    END IF;
END $$;
