-- =============================================================================
-- Login values (username, email, phone) unique only where they are used to sign in.
-- Fixes V2026101603, which refused any account whose value another account already held.
--
-- 1. Customers (role 05 / CUSTOMER) no longer hold login values. One phone can belong to many
--    customer accounts (one per device), and a customer may share a phone with a staff member.
--    Staff, investors and system administrators still hold theirs: one value, one account.
-- 2. Values that two accounts ALREADY share are tolerated: editing those accounts (name, phone,
--    role, company) keeps working. Only a NEW clash is refused (LOGIN_TAKEN).
-- 3. Deleted accounts (users.deleted_at set) give their values back.
--
-- Existing rows are not changed. Additive, safe to run again.
-- =============================================================================

-- 1 Claim: refuse only values this account did not already have -----------------
CREATE OR REPLACE FUNCTION app.claim_login_identifiers(p_table char, p_id bigint, p_values text[], p_had text[])
RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, public AS $$
DECLARE
    v      text;
    holder record;
BEGIN
    DELETE FROM login_identifiers WHERE owner_table = p_table AND owner_id = p_id;
    FOREACH v IN ARRAY p_values LOOP
        CONTINUE WHEN v IS NULL;
        INSERT INTO login_identifiers (value, owner_table, owner_id) VALUES (v, p_table, p_id)
        ON CONFLICT (value) DO NOTHING;
        SELECT owner_table, owner_id INTO holder FROM login_identifiers WHERE value = v;
        IF holder.owner_table <> p_table OR holder.owner_id <> p_id THEN
            -- already shared before this change (old data): keep working, do not refuse
            CONTINUE WHEN v = ANY (COALESCE(p_had, ARRAY[]::text[]));
            RAISE EXCEPTION 'LOGIN_TAKEN: % is already used by another account', v
                USING ERRCODE = '23505';
        END IF;
    END LOOP;
END $$;

-- 2 users: customers and deleted accounts hold nothing ---------------------------
CREATE OR REPLACE FUNCTION app.users_login_identity() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    company_domain text;
    had            text[];
BEGIN
    IF TG_OP = 'DELETE' THEN
        PERFORM app.release_login_identifiers('U', OLD.idxno);
        RETURN OLD;
    END IF;
    IF TG_OP = 'UPDATE'
       AND NEW.username     IS NOT DISTINCT FROM OLD.username
       AND NEW.email        IS NOT DISTINCT FROM OLD.email
       AND NEW.phone_number IS NOT DISTINCT FROM OLD.phone_number
       AND NEW.role         IS NOT DISTINCT FROM OLD.role
       AND NEW.tenant_id    IS NOT DISTINCT FROM OLD.tenant_id
       AND NEW.company_id   IS NOT DISTINCT FROM OLD.company_id
       AND NEW.deleted_at   IS NOT DISTINCT FROM OLD.deleted_at THEN
        RETURN NEW;                       -- sign-in, lock counters and other saves: nothing to check
    END IF;

    -- customers and deleted accounts: no login values held
    IF NEW.role IN ('05', 'CUSTOMER') OR NEW.deleted_at IS NOT NULL THEN
        PERFORM app.release_login_identifiers('U', NEW.idxno);
        RETURN NEW;
    END IF;

    -- staff (not investors) of a company with a login domain: name@domain
    IF NEW.role NOT IN ('04', 'INVESTOR') THEN
        SELECT c.login_domain INTO company_domain
          FROM companies c
         WHERE c.id = NEW.tenant_id OR c.code = NEW.company_id
         LIMIT 1;
        IF company_domain IS NOT NULL
           AND (TG_OP = 'INSERT' OR NEW.username IS DISTINCT FROM OLD.username
                OR NEW.role IS DISTINCT FROM OLD.role
                OR NEW.tenant_id IS DISTINCT FROM OLD.tenant_id
                OR NEW.company_id IS DISTINCT FROM OLD.company_id)
           AND NOT (NEW.username ~ '^[^@[:space:]]+@[^@[:space:]]+$'
                    AND lower(split_part(NEW.username, '@', 2)) = company_domain) THEN
            RAISE EXCEPTION 'LOGIN_DOMAIN: the username must look like name@%', company_domain
                USING ERRCODE = '23514';
        END IF;
    END IF;

    -- values this account already had (and was allowed to keep) before this change
    IF TG_OP = 'UPDATE' AND OLD.role NOT IN ('05', 'CUSTOMER') AND OLD.deleted_at IS NULL THEN
        had := ARRAY[app.norm_login(OLD.username), app.norm_login(OLD.email), app.norm_phone(OLD.phone_number)];
    END IF;
    PERFORM app.claim_login_identifiers('U', NEW.idxno,
        ARRAY[app.norm_login(NEW.username), app.norm_login(NEW.email), app.norm_phone(NEW.phone_number)], had);
    RETURN NEW;
END $$;

-- 3 apiuser (system administrators): same tolerance for values already shared -----
CREATE OR REPLACE FUNCTION app.apiuser_login_identity() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    had text[];
BEGIN
    IF TG_OP = 'DELETE' THEN
        PERFORM app.release_login_identifiers('A', OLD.idxno);
        RETURN OLD;
    END IF;
    IF TG_OP = 'UPDATE'
       AND NEW.username    IS NOT DISTINCT FROM OLD.username
       AND NEW.email       IS NOT DISTINCT FROM OLD.email
       AND NEW.phonenumber IS NOT DISTINCT FROM OLD.phonenumber THEN
        RETURN NEW;
    END IF;
    IF TG_OP = 'UPDATE' THEN
        had := ARRAY[app.norm_login(OLD.username), app.norm_login(OLD.email), app.norm_phone(OLD.phonenumber)];
    END IF;
    PERFORM app.claim_login_identifiers('A', NEW.idxno,
        ARRAY[app.norm_login(NEW.username), app.norm_login(NEW.email), app.norm_phone(NEW.phonenumber)], had);
    RETURN NEW;
END $$;

-- the old 3-argument claim is no longer used by anything
DROP FUNCTION IF EXISTS app.claim_login_identifiers(char, bigint, text[]);

-- 4 Existing data: customers and deleted accounts give their values back, then staff
--   who were blocked by a customer get them (system administrators first, as before).
DELETE FROM login_identifiers li
 USING users u
 WHERE li.owner_table = 'U' AND li.owner_id = u.idxno
   AND (u.role IN ('05', 'CUSTOMER') OR u.deleted_at IS NOT NULL);

INSERT INTO login_identifiers (value, owner_table, owner_id)
SELECT DISTINCT ON (v) v, t, id
  FROM (SELECT 'A'::char(1) AS t, idxno AS id,
               unnest(ARRAY[app.norm_login(username), app.norm_login(email), app.norm_phone(phonenumber)]) AS v
          FROM apiuser
        UNION ALL
        SELECT 'U'::char(1), idxno,
               unnest(ARRAY[app.norm_login(username), app.norm_login(email), app.norm_phone(phone_number)])
          FROM users
         WHERE role NOT IN ('05', 'CUSTOMER') AND deleted_at IS NULL) ids
 WHERE v IS NOT NULL
 ORDER BY v, t, id
ON CONFLICT (value) DO NOTHING;
