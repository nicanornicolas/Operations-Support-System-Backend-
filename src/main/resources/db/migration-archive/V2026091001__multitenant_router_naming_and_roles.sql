-- =============================================================================
-- V2026091001: Multi-tenant router naming & roles
--  1. Adds company ownership to locations (Sub-Location level).
--  2. Adds router_role / sub_location / suffix_letter to network_device.
--  3. Adds the same columns plus company_id to network_routers.
--  4. Deterministically renames active devices to the letter-suffix schema
--     (RTR-<CMP>[-<SUBLOC>]-<LETTER>) and mirrors into network_routers.
-- Idempotent: safe to re-run.
--
-- NOTE on topology bridging:
--   network_device.station_id is a FREE-TEXT column (e.g. 'STATION-001') and
--   must NEVER be cast to bigint. The trustworthy numeric linkage is
--   network_routers.station_idxno -> stations.idxno -> locations. All company /
--   sub-location derivation below bridges through network_routers by ip_address.
-- =============================================================================

ALTER TABLE locations ADD COLUMN IF NOT EXISTS company_id VARCHAR(50);
CREATE INDEX IF NOT EXISTS idx_locations_company ON locations(company_id);

UPDATE locations SET company_id = 'CMP-ADR-001' WHERE name ILIKE '%Ukunda%';
UPDATE locations SET company_id = 'CMP-BDK-001' WHERE name ILIKE '%Mombasa%' OR name ILIKE '%Likoni%';
UPDATE locations SET company_id = 'CMP-BSM-001' WHERE company_id IS NULL;

ALTER TABLE network_device ADD COLUMN IF NOT EXISTS router_role VARCHAR(50);
ALTER TABLE network_device ADD COLUMN IF NOT EXISTS sub_location VARCHAR(50);
ALTER TABLE network_device ADD COLUMN IF NOT EXISTS suffix_letter VARCHAR(1);

ALTER TABLE network_routers ADD COLUMN IF NOT EXISTS router_role VARCHAR(50);
ALTER TABLE network_routers ADD COLUMN IF NOT EXISTS sub_location VARCHAR(50);
ALTER TABLE network_routers ADD COLUMN IF NOT EXISTS suffix_letter VARCHAR(1);
ALTER TABLE network_routers ADD COLUMN IF NOT EXISTS company_id VARCHAR(50);

CREATE INDEX IF NOT EXISTS idx_network_routers_company ON network_routers(company_id);

-- Backfill network_routers.company_id from its own trustworthy station_idxno FK
-- (router -> station -> location -> company). No network_device.station_id cast.
UPDATE network_routers nr
SET company_id = l.company_id
FROM stations s
JOIN locations l ON l.idxno = s.location_idxno
WHERE nr.station_idxno = s.idxno
  AND nr.company_id IS NULL;

-- Any router left without a station/location lineage defaults to the platform
-- default company.
UPDATE network_routers SET company_id = COALESCE(company_id, 'CMP-BDK-001') WHERE company_id IS NULL;

-- =============================================================================
-- Deterministic rename of active devices to RTR-<CMP>[-<SUBLOC>]-<LETTER>.
-- Bridged through network_routers (ip_address) -> stations -> locations so the
-- company/sub-location come from the same source of truth as the router rows.
-- Grouped by (company, sub-location) ordered by id; letters restart at 'A'
-- within each group. Skips rows already using the letter-suffix schema.
-- =============================================================================
DO $$
DECLARE
    r RECORD;
    grp TEXT;
    last_grp TEXT := NULL;
    idx INT := 0;
    company_abbrev TEXT;
    company_display TEXT;
    sub_code TEXT;
    letter CHAR(1);
    asset_code TEXT;
    display_name TEXT;
    role_label TEXT;
BEGIN
    FOR r IN
        SELECT DISTINCT ON (d.id)
               d.id,
               d.ip_address,
               COALESCE(l.company_id, d.company_id, 'CMP-BDK-001') AS company_code,
               COALESCE(l.name, '') AS sub_location,
               d.name AS old_name
        FROM network_device d
        LEFT JOIN network_routers nr ON nr.ip_address = d.ip_address
        LEFT JOIN stations s ON s.idxno = nr.station_idxno
        LEFT JOIN locations l ON l.idxno = s.location_idxno
        WHERE d.active = TRUE
        ORDER BY d.id
    LOOP
        IF r.old_name ~ '^RTR-(BSM|BDK|ADR)(-[A-Z0-9]{1,4})?-[A-Z]$' THEN
            CONTINUE;
        END IF;

        company_abbrev := CASE
            WHEN upper(r.company_code) LIKE '%BSM%' OR upper(r.company_code) LIKE '%BEESMART%' THEN 'BSM'
            WHEN upper(r.company_code) LIKE '%ADR%' OR upper(r.company_code) LIKE '%ADRINOLD%' THEN 'ADR'
            ELSE 'BDK'
        END;
        company_display := CASE company_abbrev
            WHEN 'BSM' THEN 'Beesmart'
            WHEN 'ADR' THEN 'Adrinold'
            ELSE 'Bedak'
        END;

        -- Beesmart operates a single central hub: no sub-location token.
        sub_code := CASE
            WHEN company_abbrev = 'BSM' THEN NULL
            WHEN r.sub_location ILIKE '%ukunda%' THEN 'UKD'
            WHEN r.sub_location ILIKE '%mombasa%' THEN 'MSA'
            WHEN r.sub_location ILIKE '%likoni%' THEN 'LIK'
            WHEN r.sub_location = '' THEN NULL
            ELSE upper(left(regexp_replace(r.sub_location, '[^A-Za-z0-9]', '', 'g'), 3))
        END;

        grp := company_abbrev || '|' || COALESCE(sub_code, '');
        IF grp = last_grp THEN
            idx := idx + 1;
        ELSE
            idx := 0;
            last_grp := grp;
        END IF;

        letter := chr(65 + idx); -- 'A' + idx
        asset_code := 'RTR-' || company_abbrev || COALESCE('-' || sub_code, '') || '-' || letter;

        IF sub_code IS NULL THEN
            display_name := company_display || '-' || letter;
            role_label := CASE WHEN company_abbrev = 'BSM' AND letter = 'B' THEN 'Secondary POP / Failover' ELSE 'Core Hotspot POP' END;
        ELSE
            -- Human display name uses the curated sub-location word (Ukunda/Mombasa/Likoni),
            -- matching the standardized mapping table (e.g. "Adrinold Ukunda A").
            CASE sub_code
                WHEN 'UKD' THEN display_name := company_display || ' Ukunda ' || letter;
                WHEN 'MSA' THEN display_name := company_display || ' Mombasa ' || letter;
                WHEN 'LIK' THEN display_name := company_display || ' Likoni ' || letter;
                ELSE display_name := company_display || ' ' || initcap(r.sub_location) || ' ' || letter;
            END CASE;
            role_label := CASE
                WHEN company_abbrev = 'ADR' AND letter = 'A' THEN 'Beach Hotspot Node'
                WHEN company_abbrev = 'ADR' THEN 'Residential PPPoE Node'
                WHEN company_abbrev = 'BDK' AND sub_code = 'MSA' THEN 'Main Urban Gateway'
                WHEN company_abbrev = 'BDK' AND sub_code = 'LIK' THEN 'Ferry Hotspot POP'
                ELSE 'Hotspot POP'
            END;
        END IF;

        UPDATE network_device SET
            name = asset_code,
            description = display_name,
            router_role = role_label,
            sub_location = r.sub_location,
            suffix_letter = letter,
            company_id = r.company_code
        WHERE id = r.id;

        UPDATE network_routers SET
            name = asset_code,
            notes = display_name,
            router_role = role_label,
            sub_location = r.sub_location,
            suffix_letter = letter,
            company_id = r.company_code
        WHERE ip_address = r.ip_address;
    END LOOP;
END $$;