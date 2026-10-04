-- Safely alter pppoe_accounts column types to match dimensional ledger requirements
-- station_id: VARCHAR(50) → BIGINT (if needed)

-- Check if station_id column exists and its type
-- If it's already BIGINT, this is a no-op
-- If it's VARCHAR, we need to convert

DO $$
BEGIN
    -- Check column type and alter if needed
    IF EXISTS (
        SELECT 1 FROM information_schema.columns 
        WHERE table_name = 'pppoe_accounts' 
        AND column_name = 'station_id' 
        AND data_type = 'character varying'
    ) THEN
        -- Add temp column
        ALTER TABLE pppoe_accounts ADD COLUMN IF NOT EXISTS station_id_new BIGINT;
        
        -- Convert data
        UPDATE pppoe_accounts 
        SET station_id_new = CASE 
            WHEN station_id ~ '^[0-9]+$' THEN station_id::BIGINT 
            ELSE NULL 
        END
        WHERE station_id IS NOT NULL;
        
        -- Drop old and rename
        ALTER TABLE pppoe_accounts DROP COLUMN station_id;
        ALTER TABLE pppoe_accounts RENAME COLUMN station_id_new TO station_id;
        
        -- Create index
        CREATE INDEX IF NOT EXISTS idx_pppoe_accounts_station_id ON pppoe_accounts(station_id);
    END IF;
END $$;
