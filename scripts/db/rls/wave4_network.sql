-- Row security wave 4: network. NOT a Flyway migration yet (rehearsal copy only).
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

-- An investor's login reads the routers they own or owned (so past revenue still names its
-- router), and those routers' station, router record and health readings. Nothing else.
CALL app.allow_investor_read_where('network_device',
    'EXISTS (SELECT 1 FROM public.router_ownership_history o
              WHERE o.router_id = network_device.id AND o.investor_id = (SELECT app.investor_id()))');
CALL app.allow_investor_read_where('network_routers',
    'EXISTS (SELECT 1 FROM public.network_device nd WHERE nd.router_id = network_routers.idxno)');
CALL app.allow_investor_read_where('stations',
    'EXISTS (SELECT 1 FROM public.network_device nd WHERE nd.station_id = stations.idxno::text)');
CALL app.allow_investor_read_where('router_health_snapshots',
    'EXISTS (SELECT 1 FROM public.network_routers nr WHERE nr.idxno = router_health_snapshots.router_id)');
