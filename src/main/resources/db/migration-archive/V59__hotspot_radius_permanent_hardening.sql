-- V59__hotspot_radius_permanent_hardening.sql
--
-- Permanent hardening for the hotspot/PPPoE RADIUS backend. This single migration
-- covers three concerns:
--
--  1. radacct(acctuniqueid) UNIQUE constraint (defensive). FreeRADIUS accounting
--     inserts use `ON CONFLICT (AcctUniqueId) DO UPDATE`, which requires a unique
--     constraint/index on acctuniqueid or PostgreSQL raises 42P10. This is only
--     relevant when this database actually holds radacct (FreeRADIUS may use a
--     separate database); the block is a no-op otherwise so boot never breaks.
--  2. Purge invalid radcheck attributes: the obsolete `ConcurrentUserLimit`
--     attribute (removed from code) and any `Login-Time` rows carrying the Swagger
--     placeholder `"string"` (unparseable by FreeRADIUS -> Access-Reject).
--  3. Clean package placeholders: `login_time_window = 'string'` rows in
--     net_packages / pppoe_packages that feed the bad Login-Time inserts.
--  4. MAC self-heal: align MAC usernames with the hotspot path — a MAC username
--     should carry only Cleartext-Password (= the MAC), not NT/MD5 hashes.

-- 1. radacct UNIQUE (defensive, no-op when radacct is absent)
DO $$
DECLARE
    radacct_oid regclass := to_regclass('radacct');
    uq_present   boolean;
BEGIN
    IF radacct_oid IS NULL THEN
        -- radacct is not managed by this database (FreeRADIUS uses its own
        -- radius database). Nothing to do.
        RETURN;
    END IF;

    -- A UNIQUE constraint, PRIMARY KEY, or UNIQUE index covering exactly
    -- acctuniqueid satisfies PostgreSQL's `ON CONFLICT (AcctUniqueId)` target.
    SELECT EXISTS (
        SELECT 1 FROM pg_constraint c
        WHERE c.conrelid = radacct_oid
          AND c.contype IN ('u', 'p')
          AND c.conkey = ARRAY(
                SELECT attnum::smallint FROM pg_attribute
                WHERE attrelid = radacct_oid AND attnum > 0 AND attname = 'acctuniqueid'
          )
    )
    OR EXISTS (
        SELECT 1 FROM pg_index i
        JOIN pg_class t ON t.oid = i.indrelid
        WHERE t.oid = radacct_oid
          AND i.indisunique
          AND i.indkey::text = (
                SELECT attnum::text FROM pg_attribute
                WHERE attrelid = radacct_oid AND attnum > 0 AND attname = 'acctuniqueid'
          )
          AND NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.conindid = i.indexrelid)
    )
    INTO uq_present;

    IF NOT uq_present THEN
        -- Clear any duplicate acctuniqueid rows (keep the lowest radacctid / earliest
        -- session) so adding the constraint cannot fail on pre-existing collisions.
        DELETE FROM radacct a
         USING radacct b
         WHERE a.acctuniqueid = b.acctuniqueid
           AND a.radacctid > b.radacctid;

        CREATE UNIQUE INDEX uq_radacct_acctuniqueid ON radacct(acctuniqueid);
    END IF;
END $$;

-- 2. Purge invalid radcheck attributes
DELETE FROM radcheck WHERE attribute = 'ConcurrentUserLimit';

DELETE FROM radcheck
WHERE attribute = 'Login-Time'
  AND (value ILIKE 'string' OR value IS NULL);

-- 3. Clean package placeholders
UPDATE net_packages SET login_time_window = NULL WHERE login_time_window IN ('string', '');
UPDATE pppoe_packages SET login_time_window = NULL WHERE login_time_window IN ('string', '');

-- 4. MAC self-heal (aligns with hotspot path: Cleartext-Password = MAC only)
UPDATE radcheck
SET value = username
WHERE attribute = 'Cleartext-Password'
  AND username ~* '^([0-9A-F]{2}[:-]){5}[0-9A-F]{2}$';

DELETE FROM radcheck
WHERE attribute IN ('NT-Password', 'MD5-Password')
  AND username ~* '^([0-9A-F]{2}[:-]){5}[0-9A-F]{2}$';
