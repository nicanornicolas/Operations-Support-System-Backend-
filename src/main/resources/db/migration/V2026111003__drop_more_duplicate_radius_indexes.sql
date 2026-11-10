-- Second round of BE-22 (first: V2026101811). Drop RADIUS-table indexes that copy another index
-- or are unused, because every write maintains all of them. FreeRADIUS runs about 1.8 million
-- interim updates on radacct (acctupdatetime is indexed, so none of them is a HOT update and each
-- writes every radacct index) and 1.85 million inserts into radpostauth (one per sign-in attempt).
-- The router "I restarted" bursts after power cuts queue on exactly these writes.
--
-- Evidence (production, 10 Nov 2026, pg_stat_user_indexes; stats_reset is null, so the counts
-- cover the database's whole life):
--   radacct      idx_radacct_username      1.2M scans, exact copy of ix_radacct_username (13.9M)
--                radacct_updatetime_idx    82k, 39 MB; idx_radacct_acctupdatetime (795k) starts
--                                          with the same column
--                radacct_acctstoptime      356k; radacct_stop_start_idx (512k) starts with it
--                radacct_acctsessionid     0 scans (FreeRADIUS matches on AcctUniqueId)
--                radacct_nasipaddress      9 scans (the app compares split_part(nasipaddress), which
--                                          a plain index cannot serve; closes use radacct_bulk_close)
--   radcheck     radcheck_username_idx     9, copy of idx_radcheck_username
--                radcheck_username         2,971, copy of idx_radcheck_username_attribute (unique)
--   radreply     radreply_username         0, copy of idx_radreply_user_attr
--                radreply_username_idx     10, copy of idx_radreply_username
--   radpostauth  radpostauth_username_idx  0, copy of radpostauth_username
--                radpostauth_class_idx     0
-- Kept: radacct_acctstarttime (4.5M scans, smaller than radacct_start_user_idx), both indexes the
-- startup validator requires (idx_radacct_username_upper, idx_radacct_callingstationid_upper) and
-- ix_radacct_upper_callingstation (4.1M scans; the partial required one does not serve all of them).
--
-- On production these are dropped by hand first with DROP INDEX CONCURRENTLY, so this migration is
-- a no-op there. Elsewhere, DROP INDEX takes a short exclusive lock; the change itself is instant.

DROP INDEX IF EXISTS public.idx_radacct_username;
DROP INDEX IF EXISTS public.radacct_updatetime_idx;
DROP INDEX IF EXISTS public.radacct_acctstoptime;
DROP INDEX IF EXISTS public.radacct_acctsessionid;
DROP INDEX IF EXISTS public.radacct_nasipaddress;

DROP INDEX IF EXISTS public.radcheck_username_idx;
DROP INDEX IF EXISTS public.radcheck_username;

DROP INDEX IF EXISTS public.radreply_username;
DROP INDEX IF EXISTS public.radreply_username_idx;

DROP INDEX IF EXISTS public.radpostauth_username_idx;
DROP INDEX IF EXISTS public.radpostauth_class_idx;
