-- The "Link MikroTik" menu item opens zero-touch provisioning.
--
-- It opened /network/routers/onboard, the old wizard that connects to a router's own address
-- with a username and password. A router behind Starlink or a provider's NAT cannot be reached
-- that way, so the screen could never link our sites, yet it was the one the menu offered
-- (2026-10-20 investigation: Tukutane and Kona Mbaya were moved to another billing system).
-- Zero-touch provisioning lives at /network/routers/setup. The permission key stays the same,
-- so who may link a router does not change; the old wizard is now for SYSADMIN only (frontend).
UPDATE menu_items
   SET route = '/network/routers/setup'
 WHERE permission_key = 'nav-network_routers_onboard'
   AND route = '/network/routers/onboard';
