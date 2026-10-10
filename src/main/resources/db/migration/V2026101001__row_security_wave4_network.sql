-- Row security, wave 4: network (tenancy step 4).
--
-- Rehearsed 2026-10-09 on the production copy as ibs_app: on/off comparison of 16 screens for
-- 5 callers; the signed hotspot portal, router login page download, the investor's router
-- screen, the RADIUS accounting webhook; router provisioning end to end (token, anonymous
-- script fetch, completion, spent and forged tokens refused) on a copy with every router
-- address on loopback; scheduled jobs and a production-like start with waves 1 to 5 secured.
-- Needs V2026100908 (investor read-through helper), live since 2026-10-09.
-- Production data checked 2026-10-10: no router filed under a retired or unknown company.
--
-- The way back for one table, no deploy needed:
--   CALL app.unsecure_tenant_table('network_device');

CALL app.secure_tenant_table('locations');
CALL app.secure_tenant_table('stations');
CALL app.secure_tenant_table('network_routers');
CALL app.secure_tenant_table('network_device');
CALL app.secure_tenant_table('network_ip_pool');
CALL app.secure_tenant_table('network_outages');
CALL app.secure_tenant_table('network_credentials');
CALL app.secure_tenant_table('router_health_snapshots');
CALL app.secure_tenant_table('provisioning_sessions');
CALL app.secure_tenant_table('tenant_network_blocks');
CALL app.secure_tenant_table('asset_item');

CALL app.allow_investor_read_where('network_device',
    'EXISTS (SELECT 1 FROM public.router_ownership_history o
              WHERE o.router_id = network_device.id AND o.investor_id = (SELECT app.investor_id()))');
CALL app.allow_investor_read_where('network_routers',
    'EXISTS (SELECT 1 FROM public.network_device nd WHERE nd.router_id = network_routers.idxno)');
CALL app.allow_investor_read_where('stations',
    'EXISTS (SELECT 1 FROM public.network_device nd WHERE nd.station_id = stations.idxno::text)');
CALL app.allow_investor_read_where('router_health_snapshots',
    'EXISTS (SELECT 1 FROM public.network_routers nr WHERE nr.idxno = router_health_snapshots.router_id)');
