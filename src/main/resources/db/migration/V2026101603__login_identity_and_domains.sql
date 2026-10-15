-- =============================================================================
-- Sign-in by email, phone or username, and a login domain per company.
--
-- 1. companies.login_domain: the part after @ in staff usernames (admin@spl.com -> spl.com).
-- 2. app.norm_login / app.norm_phone: one spelling per value (lower case; phones as +2547...).
-- 3. login_identifiers: every username, email and phone of every account (users and apiuser),
--    unique across all three kinds and all companies, so one typed value finds one account.
--    Kept by triggers on users and apiuser, so every path that saves an account is covered.
-- 4. Staff of a company that has a login domain must have a username ending in @<domain>
--    (checked when the account is created or its username/company/role changes).
-- Existing accounts are not changed. Additive and safe to run again.
-- =============================================================================

-- 1 ---------------------------------------------------------------------------
ALTER TABLE companies ADD COLUMN IF NOT EXISTS login_domain varchar(120);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_companies_login_domain') THEN
        ALTER TABLE companies ADD CONSTRAINT ck_companies_login_domain
            CHECK (login_domain IS NULL
                   OR login_domain ~ '^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*$');
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS ux_companies_login_domain
    ON companies (login_domain) WHERE login_domain IS NOT NULL;

-- 2 ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION app.norm_login(p text) RETURNS text
LANGUAGE sql IMMUTABLE PARALLEL SAFE AS
$$ SELECT NULLIF(lower(btrim(p)), '') $$;

-- Kenyan numbers by default: 0712..., 712..., 254712..., +254712... all become +254712...
CREATE OR REPLACE FUNCTION app.norm_phone(p text) RETURNS text
LANGUAGE plpgsql IMMUTABLE PARALLEL SAFE AS $$
DECLARE
    d text;
BEGIN
    IF p IS NULL THEN
        RETURN NULL;
    END IF;
    d := regexp_replace(p, '[^0-9]', '', 'g');
    IF length(d) < 7 THEN
        RETURN NULL;
    END IF;
    IF left(btrim(p), 1) = '+' THEN
        RETURN '+' || d;
    END IF;
    IF length(d) = 10 AND left(d, 1) = '0' THEN
        RETURN '+254' || substr(d, 2);
    END IF;
    IF length(d) = 9 AND left(d, 1) IN ('7', '1') THEN
        RETURN '+254' || d;
    END IF;
    RETURN '+' || d;
END $$;

-- 3 ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS login_identifiers (
    value       varchar(200) PRIMARY KEY,   -- normalised username, email or phone
    owner_table char(1)      NOT NULL,      -- U = users, A = apiuser (system administrators)
    owner_id    bigint       NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_login_identifiers_owner ON login_identifiers (owner_table, owner_id);

-- Nobody reads or writes this table directly: only the two functions below (they run as owner).
REVOKE ALL ON login_identifiers FROM PUBLIC;

CREATE OR REPLACE FUNCTION app.claim_login_identifiers(p_table char, p_id bigint, p_values text[])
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
            RAISE EXCEPTION 'LOGIN_TAKEN: % is already used by another account', v
                USING ERRCODE = '23505';
        END IF;
    END LOOP;
END $$;

CREATE OR REPLACE FUNCTION app.release_login_identifiers(p_table char, p_id bigint)
RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, public AS $$
BEGIN
    DELETE FROM login_identifiers WHERE owner_table = p_table AND owner_id = p_id;
END $$;

-- 4 ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION app.users_login_identity() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    company_domain text;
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
       AND NEW.company_id   IS NOT DISTINCT FROM OLD.company_id THEN
        RETURN NEW;                       -- sign-in, lock counters and other saves: nothing to check
    END IF;

    -- staff (not investors, not customers) of a company with a login domain: name@domain
    IF NEW.role NOT IN ('04', '05', 'INVESTOR', 'CUSTOMER') THEN
        SELECT c.login_domain INTO company_domain
          FROM companies c
         WHERE c.id = NEW.tenant_id OR c.code = NEW.company_id
         LIMIT 1;
        IF company_domain IS NOT NULL
           AND NOT (NEW.username ~ '^[^@[:space:]]+@[^@[:space:]]+$'
                    AND lower(split_part(NEW.username, '@', 2)) = company_domain) THEN
            RAISE EXCEPTION 'LOGIN_DOMAIN: the username must look like name@%', company_domain
                USING ERRCODE = '23514';
        END IF;
    END IF;

    PERFORM app.claim_login_identifiers('U', NEW.idxno,
        ARRAY[app.norm_login(NEW.username), app.norm_login(NEW.email), app.norm_phone(NEW.phone_number)]);
    RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION app.apiuser_login_identity() RETURNS trigger
LANGUAGE plpgsql AS $$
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
    PERFORM app.claim_login_identifiers('A', NEW.idxno,
        ARRAY[app.norm_login(NEW.username), app.norm_login(NEW.email), app.norm_phone(NEW.phonenumber)]);
    RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS trg_users_login_identity ON users;
CREATE TRIGGER trg_users_login_identity AFTER INSERT OR UPDATE OR DELETE ON users
    FOR EACH ROW EXECUTE FUNCTION app.users_login_identity();

DROP TRIGGER IF EXISTS trg_apiuser_login_identity ON apiuser;
CREATE TRIGGER trg_apiuser_login_identity AFTER INSERT OR UPDATE OR DELETE ON apiuser
    FOR EACH ROW EXECUTE FUNCTION app.apiuser_login_identity();

-- 5 Existing accounts: register their values. System administrators first; when two accounts
--   already share a value, the first keeps it and the other is reported (nothing is changed).
INSERT INTO login_identifiers (value, owner_table, owner_id)
SELECT DISTINCT ON (v) v, t, id
  FROM (SELECT 'A'::char(1) AS t, idxno AS id,
               unnest(ARRAY[app.norm_login(username), app.norm_login(email), app.norm_phone(phonenumber)]) AS v
          FROM apiuser
        UNION ALL
        SELECT 'U'::char(1), idxno,
               unnest(ARRAY[app.norm_login(username), app.norm_login(email), app.norm_phone(phone_number)])
          FROM users) ids
 WHERE v IS NOT NULL
 ORDER BY v, t, id
ON CONFLICT (value) DO NOTHING;

DO $$
DECLARE
    shared int;
BEGIN
    SELECT count(*) INTO shared
      FROM (SELECT v
              FROM (SELECT 'A' AS t, idxno AS id,
                           unnest(ARRAY[app.norm_login(username), app.norm_login(email), app.norm_phone(phonenumber)]) AS v
                      FROM apiuser
                    UNION ALL
                    SELECT 'U', idxno,
                           unnest(ARRAY[app.norm_login(username), app.norm_login(email), app.norm_phone(phone_number)])
                      FROM users) ids
             WHERE v IS NOT NULL
             GROUP BY v
            HAVING count(DISTINCT (t, id)) > 1) s;
    IF shared > 0 THEN
        RAISE WARNING 'login identity: % value(s) are shared by more than one account; those accounts sign in only by their username until fixed', shared;
    END IF;
END $$;

-- 6 Fast look-ups for sign-in -------------------------------------------------
CREATE INDEX IF NOT EXISTS ix_users_login_username ON users (lower(username));
CREATE INDEX IF NOT EXISTS ix_users_login_email    ON users (lower(email));
CREATE INDEX IF NOT EXISTS ix_users_login_phone    ON users (app.norm_phone(phone_number));