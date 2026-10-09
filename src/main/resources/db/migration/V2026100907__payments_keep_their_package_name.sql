-- A payment keeps the name and category of the package it was sold with.
--
-- Until now the payments list read both from net_packages at display time. Two problems:
--   * a package that is renamed later renames every past sale;
--   * packages became company-owned on 2026-10-05, and older sales of one company point at a
--     package that now belongs to another. Under row security a company cannot read another
--     company's package, so those sales would show no package at all.
-- Sessions already keep their own package name; payments now do the same.
--
-- Existing payments are filled from the package they point at (this migration reads every
-- company's packages; the application cannot). New payments are filled by a trigger from
-- the buyer's own package, so no application code has to remember to set it.
-- Safe to run more than once.

ALTER TABLE trigger_payments ADD COLUMN IF NOT EXISTS package_name     varchar(255);
ALTER TABLE trigger_payments ADD COLUMN IF NOT EXISTS package_category varchar(50);

UPDATE trigger_payments t
   SET package_name     = COALESCE(t.package_name, p.package_name),
       package_category = COALESCE(t.package_category, p.package_category)
  FROM net_packages p
 WHERE p.idxno = t.package_id
   AND (t.package_name IS NULL OR t.package_category IS NULL);

CREATE OR REPLACE FUNCTION app.payment_keeps_package_name() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.package_id IS NOT NULL AND (NEW.package_name IS NULL OR NEW.package_category IS NULL) THEN
        SELECT COALESCE(NEW.package_name, p.package_name), COALESCE(NEW.package_category, p.package_category)
          INTO NEW.package_name, NEW.package_category
          FROM public.net_packages p
         WHERE p.idxno = NEW.package_id;
    END IF;
    RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS trg_payment_keeps_package_name ON trigger_payments;
CREATE TRIGGER trg_payment_keeps_package_name BEFORE INSERT OR UPDATE OF package_id ON trigger_payments
    FOR EACH ROW EXECUTE FUNCTION app.payment_keeps_package_name();
