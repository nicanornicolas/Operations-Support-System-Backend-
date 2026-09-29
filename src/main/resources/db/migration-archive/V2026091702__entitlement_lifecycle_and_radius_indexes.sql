-- =============================================================================
-- V2026091702: Entitlement lifecycle & RADIUS lookup indexes
--  C-04 : radreply has NO compound unique - MAB writes use delete-then-insert;
--         this compound index accelerates those lookups.
--         (radcheck (username, attribute) unique already exists - V36 - not re-added.)
--  F5   : entropy for the EntitlementExpiryScheduler sweep.
--  ADR-02: canonical unique index on customer_devices.mac_address (additive only).
--  CPE  : partial index for active radacct lookups (CpeCorrelationNamingService, ipam).
-- Idempotent: safe to re-run.
-- =============================================================================

CREATE INDEX IF NOT EXISTS idx_radreply_user_attr ON radreply (username, attribute);

CREATE INDEX IF NOT EXISTS idx_service_entitlements_sweep ON service_entitlements (status, expires_at);

CREATE UNIQUE INDEX IF NOT EXISTS uq_customer_devices_mac ON customer_devices (mac_address);

-- CPE correlation sweep (CpeCorrelationNamingService):
-- the query filters radacct on callingstationid + acctstoptime IS NULL, joins
-- pppoe_accounts on username, and counts siblings on (parent_mikrotik_id, router_role).
-- A plain (username) partial index would duplicate V23 idx_radacct_active_lookup and
-- would NOT serve the callingstationid filter — hence the covering index below instead.
CREATE INDEX IF NOT EXISTS idx_radacct_active_cpe
    ON radacct (callingstationid)
    WHERE acctstoptime IS NULL AND callingstationid IS NOT NULL AND callingstationid <> '';
CREATE INDEX IF NOT EXISTS idx_pppoe_accounts_username ON pppoe_accounts (username);
CREATE INDEX IF NOT EXISTS idx_network_routers_parent_role ON network_routers (parent_mikrotik_id, router_role);