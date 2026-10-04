-- V21: Update hotspot_session.payment_id to UUID to match TriggerPayment
-- Ported from reference repo V14

-- Drop old payment_id column if it exists as INTEGER
DO $$
DECLARE
    constraint_name TEXT;
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_name = 'hotspot_session' AND column_name = 'payment_id'
        AND data_type IN ('integer', 'bigint')
    ) THEN
        -- Drop any foreign key constraint on payment_id before dropping the column
        SELECT conname INTO constraint_name
        FROM pg_constraint
        WHERE conrelid = 'hotspot_session'::regclass
        AND contype = 'f'
        AND conkey @> (
            SELECT array_agg(attnum)
            FROM pg_attribute
            WHERE attrelid = 'hotspot_session'::regclass
            AND attname = 'payment_id'
        )
        LIMIT 1;

        IF constraint_name IS NOT NULL THEN
            EXECUTE 'ALTER TABLE hotspot_session DROP CONSTRAINT ' || constraint_name;
        END IF;

        ALTER TABLE hotspot_session DROP COLUMN payment_id;
        ALTER TABLE hotspot_session ADD COLUMN payment_id UUID;
    END IF;
END
$$;