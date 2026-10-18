-- BE-22: drop indexes that copy another index exactly or were never used, and add the one the
-- live-session query now needs.
--
-- Evidence (production, 17 Oct 2026, pg_stat_user_indexes; stats_reset is null, so the counts
-- cover the database's whole life): every index below is either an exact copy of another index on
-- the same columns, or has 0 scans. Each RADIUS interim update writes every radacct index, so a
-- dropped copy is write work saved on the busiest table.
--
-- Kept on purpose although unused: idx_hs_mpesa_ref (backs findByMpesaReference on the payment
-- path) and radacct_acctsessionid (the one remaining index on that column). The production-only
-- ix_radacct_* indexes are not touched: they are in heavy use, and their definitions are not in
-- the repository yet.
--
-- DROP INDEX takes a short exclusive lock on its table; the catalogue change itself is instant.

-- radacct: copies of idx_radacct_username, uq_radacct_acctuniqueid and radacct_acctsessionid
DROP INDEX IF EXISTS public.radacct_username;
DROP INDEX IF EXISTS public.radacct_acctuniqueid;
DROP INDEX IF EXISTS public.idx_radacct_acctsessionid;
-- radacct: (nasipaddress, acctstoptime), 0 scans; NAS-wide closes use radacct_bulk_close
DROP INDEX IF EXISTS public.radacct_nasip_stop_idx;

-- hotspot_session: copy of idx_hotspot_session_mac_address (both btree (mac_address))
DROP INDEX IF EXISTS public.idx_hs_mac;

-- router_health_snapshots: copy of idx_router_health_snapshots_router_created
-- (both btree (router_id, created_at DESC)); 8.6 MB of the table's 43 MB
DROP INDEX IF EXISTS public.idx_snapshot_router_time;

-- hotspot_session: the live-session query checks UPPER(mac_address) against the RADIUS username
-- and calling-station id, one probe each (BE-21)
CREATE INDEX IF NOT EXISTS idx_hotspot_session_mac_upper
    ON public.hotspot_session (UPPER(mac_address));
