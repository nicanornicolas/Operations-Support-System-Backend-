-- =============================================================================
-- V2026092631: Equipment data quality, install date, audited history,
--              case-insensitive uniqueness (BACKEND_API_CONCERNS #11, #20)
--
--   PRE-DEPLOY: run the "equipment" section of
--   src/main/resources/db/audit/pre_deploy_audit.sql first. It lists every
--   asset_tag / serial_number that collides case-insensitively after trimming.
--   This migration refuses to run (RAISE EXCEPTION, nothing applied) while any
--   collision exists, because silently skipping the unique index would leave
--   the rule unenforced.
--
--   asset_item
--     serial_number   now nullable: a missing serial is stored as NULL, never as
--                     an invented value.
--     data_quality    VERIFIED | PLACEHOLDER | MISSING (the serial only; the
--                     asset tag is an internal label and is never judged)
--                       MISSING     serial_number is NULL or blank
--                       PLACEHOLDER serial matches the placeholder pattern below,
--                                   or an operator flagged it
--                       VERIFIED    otherwise, or an operator confirmed it with
--                                   an audited reason
--     installed_at    last time the asset moved to INSTALLED (EAT wall clock,
--                     like every other timestamp column in this schema).
--   asset_item_history
--     operator_username, change_types, changes ({field:{from,to}}), reason.
--   Unique indexes on lower(btrim(asset_tag)) and lower(btrim(serial_number)).
--
--   Placeholder pattern. It MUST stay identical to
--   com.ikonex.ibs_api.equipment.service.EquipmentDataQuality.PLACEHOLDER_REGEX
--   (applied case-insensitively to the trimmed serial). Only unambiguous
--   stand-ins; shapes real serials use (e.g. S + digits) are NOT matched:
--     N/A, NA, NONE, NULL, NIL, UNKNOWN, TBD, TBA, PENDING, PLACEHOLDER,
--     NOSERIAL/NO-SERIAL/NO SERIAL, NOT AVAILABLE, runs of - / 0 / X / ?,
--     and the prefixes PLACEHOLDER-, TEMP-, TMP-, NOSERIAL-, UNKNOWN-
--     (separator - _ or space).
--
--   Idempotent: every statement is guarded or re-runnable. The data_quality and
--   installed_at backfills run only in the same execution that adds the column,
--   so a re-run can never overwrite an operator's later decision.
-- =============================================================================

ALTER TABLE asset_item ALTER COLUMN serial_number DROP NOT NULL;

-- Blank serials become NULL (a blank is not a serial). Re-runnable.
UPDATE asset_item SET serial_number = NULL
 WHERE serial_number IS NOT NULL AND btrim(serial_number) = '';

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                    WHERE table_name = 'asset_item' AND column_name = 'data_quality') THEN
        ALTER TABLE asset_item ADD COLUMN data_quality VARCHAR(20) NOT NULL DEFAULT 'VERIFIED';

        UPDATE asset_item SET data_quality = 'MISSING' WHERE serial_number IS NULL;

        UPDATE asset_item SET data_quality = 'PLACEHOLDER'
         WHERE serial_number IS NOT NULL
           AND btrim(serial_number) ~* '^(N/?A|NONE|NULL|NIL|UNKNOWN|TBD|TBA|PENDING|PLACEHOLDER|NO[ _-]?SERIAL|NOT[ _-]?AVAILABLE|-+|0+|X+|\?+|(PLACEHOLDER|TEMP|TMP|NO[ _-]?SERIAL|UNKNOWN)[ _-].*)$';
    END IF;

    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                    WHERE table_name = 'asset_item' AND column_name = 'installed_at') THEN
        ALTER TABLE asset_item ADD COLUMN installed_at TIMESTAMP;

        -- The LAST move to INSTALLED: the first INSTALLED history row after the
        -- most recent non-INSTALLED row; else created_at. Approximate for legacy
        -- rows by construction (history only has post-write snapshots); exact for
        -- every transition after this release.
        UPDATE asset_item ai
           SET installed_at = COALESCE(
                   (SELECT MIN(h.created_at) FROM asset_item_history h
                     WHERE h.asset_id = ai.asset_id
                       AND h.status = 'INSTALLED'
                       AND h.created_at > COALESCE(
                               (SELECT MAX(h2.created_at) FROM asset_item_history h2
                                 WHERE h2.asset_id = ai.asset_id AND h2.status IS DISTINCT FROM 'INSTALLED'),
                               '-infinity'::timestamp)),
                   ai.created_at)
         WHERE ai.status = 'INSTALLED';
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_asset_item_data_quality') THEN
        ALTER TABLE asset_item ADD CONSTRAINT ck_asset_item_data_quality
            CHECK (data_quality IN ('VERIFIED', 'PLACEHOLDER', 'MISSING'));
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_asset_item_company ON asset_item (company_id);
CREATE INDEX IF NOT EXISTS idx_asset_item_data_quality ON asset_item (data_quality);

ALTER TABLE asset_item_history ADD COLUMN IF NOT EXISTS operator_username VARCHAR(100);
ALTER TABLE asset_item_history ADD COLUMN IF NOT EXISTS change_types TEXT[];
ALTER TABLE asset_item_history ADD COLUMN IF NOT EXISTS changes JSONB;
ALTER TABLE asset_item_history ADD COLUMN IF NOT EXISTS reason VARCHAR(500);

-- Case-insensitive, whitespace-insensitive uniqueness. See PRE-DEPLOY above.
DO $$
DECLARE
    tag_conflicts    INT;
    serial_conflicts INT;
BEGIN
    SELECT COUNT(*) INTO tag_conflicts FROM (
        SELECT lower(btrim(asset_tag)) FROM asset_item GROUP BY 1 HAVING COUNT(*) > 1) t;
    SELECT COUNT(*) INTO serial_conflicts FROM (
        SELECT lower(btrim(serial_number)) FROM asset_item
         WHERE serial_number IS NOT NULL GROUP BY 1 HAVING COUNT(*) > 1) s;
    IF tag_conflicts > 0 OR serial_conflicts > 0 THEN
        RAISE EXCEPTION 'asset_item has % asset_tag and % serial_number values that collide case-insensitively. Run the equipment section of src/main/resources/db/audit/pre_deploy_audit.sql to list them, fix, then re-run.',
            tag_conflicts, serial_conflicts;
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uq_asset_item_asset_tag_ci ON asset_item (lower(btrim(asset_tag)));
CREATE UNIQUE INDEX IF NOT EXISTS uq_asset_item_serial_number_ci ON asset_item (lower(btrim(serial_number)))
    WHERE serial_number IS NOT NULL;
