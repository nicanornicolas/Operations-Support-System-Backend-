-- V20: Drop old trigger_payments idxno column if id was added and exists
-- Ported from reference repo V13

DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_name = 'trigger_payments' AND column_name = 'id'
        AND data_type = 'uuid'
    ) THEN
        -- Drop foreign key constraint from hotspot_session if it exists (references idxno)
        IF EXISTS (
            SELECT 1 FROM pg_constraint
            WHERE conname = 'hotspot_session_payment_id_fkey'
            AND conrelid = 'hotspot_session'::regclass
        ) THEN
            ALTER TABLE hotspot_session DROP CONSTRAINT hotspot_session_payment_id_fkey;
        END IF;

        -- Drop old primary key constraint if still on idxno
        IF EXISTS (
            SELECT 1 FROM pg_constraint WHERE conname = 'trigger_payments_pkey'
            AND conrelid = 'trigger_payments'::regclass
        ) THEN
            ALTER TABLE trigger_payments DROP CONSTRAINT trigger_payments_pkey;
        END IF;

        -- Drop idxno column if it exists (replaced by id)
        ALTER TABLE trigger_payments DROP COLUMN IF EXISTS idxno;

        -- Make id the primary key
        IF NOT EXISTS (
            SELECT 1 FROM pg_constraint WHERE conname = 'trigger_payments_pkey'
        ) THEN
            ALTER TABLE trigger_payments ADD PRIMARY KEY (id);
        END IF;
    END IF;
END
$$;