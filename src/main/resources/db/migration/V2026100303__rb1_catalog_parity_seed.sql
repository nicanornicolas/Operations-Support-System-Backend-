-- =============================================================================
-- RB-1.1 - catalog parity seed (fail-closed navigation).
--
-- Makes menu_items and role_menu_permissions cover every route the static
-- frontend navs expose, so flipping the layout to API-only nav cannot hide a
-- page. Derived from internet-billing-systemf config/nav-*.ts. Additive and
-- idempotent: missing rows are inserted; PRE-EXISTING rows are never
-- modified (ON CONFLICT DO NOTHING), so any legacy partial flags they already carry
-- are preserved. Only newly inserted rows receive the flags listed in section 2.
--
-- RB-1.0 acceptance (run on prod/clone BEFORE deploying the frontend flip):
--   A) every static-nav route exists in menu_items (is_active);
--   B) every (role_code, route) has a can_view role_menu_permissions row.
--
-- Intentional behavior change: for NEWLY seeded rows, create/edit/delete follow this
-- catalog. ADMIN (01) and MANAGEMENT (02) get full flags; staff/investor/customer get
-- view-only; /system/users additionally grants 02/03 view-only to match that
-- endpoint's @PreAuthorize role list. Pre-existing rows keep their flags, so buttons
-- that were silently enabled may disable on new rows only.
--
-- Note: idxno 19 and 33 are both active with route /system/packages (pre-existing
-- duplicate). Section 2 joins each role route to a single canonical menu row (lowest
-- idxno) to avoid double-granting the same route.
--
-- Do NOT edit V2026092904/3004/3005/2026100201/2026100301/2026100302.
-- =============================================================================

-- 1. Missing menu_items for static-nav routes.
INSERT INTO menu_items (parent_id, label, route, icon, sort_order, is_active, menu_id)
SELECT 0, v.label, v.route, v.icon, v.sort_order, true,
       'nav-' || regexp_replace(trim(both '/' from v.route), '[/]', '_', 'g')
  FROM (VALUES
        ('/dashboard/overview', 'Overview', 'layout-dashboard', 10),
        ('/customers', 'Subscribers', 'users', 20),
        ('/customers/all', 'Directory', 'users', 30),
        ('/portal/pppoe', 'PPPoE Clients', 'wifi', 40),
        ('/network/regions', 'Regions', 'globe', 50),
        ('/network/locations', 'Locations', 'map-pin', 60),
        ('/network/stations', 'Stations/POPs', 'database', 70),
        ('/network/routers', 'Routers (Edge)', 'server', 80),
        ('/network/routers/onboard', 'Link MikroTik', 'router', 90),
        ('/network/equipment', 'Equipment', 'package', 100),
        ('/network/ip-pools', 'IP Pools', 'database', 110),
        ('/network/ip-mappings', 'IP Mappings', 'network', 120),
        ('/network/live-sessions', 'Live Sessions', 'activity', 130),
        ('/communications/bulk-email', 'Bulk Email', 'mail', 140),
        ('/customers/tickets', 'Tickets', 'headphones', 150),
        ('/finance', 'Executive Dashboard', 'bar-chart-3', 160),
        ('/finance/ledger', 'Chart of Accounts', 'book-open', 170),
        ('/finance/expenses', 'Expenses', 'receipt', 180),
        ('/finance/statements', 'Statements', 'file-text', 190),
        ('/finance/vouchers', 'Vouchers', 'credit-card', 200),
        ('/finance/reconciliation', 'M-Pesa Reconciliation', 'rotate-cw', 210),
        ('/finance/billing', 'Billing', 'credit-card', 220),
        ('/finance/billing/payments', 'Payments', 'credit-card', 230),
        ('/finance/billing/invoices', 'Invoices', 'file-text', 240),
        ('/analytics', 'Analytics', 'bar-chart-3', 250),
        ('/system/companies', 'Companies', 'building-2', 260),
        ('/system/packages', 'Packages', 'package', 270),
        ('/system/users', 'System Users', 'user-cog', 280),
        ('/system/access', 'Access Control', 'shield-check', 290),
        ('/system/audit', 'Audit Logs', 'scroll-text', 300),
        ('/settings/alerts', 'Alert Channels', 'bell', 310),
        ('/network/mikrotik', 'MikroTik Devices', 'router', 320),
        ('/finance/investor', 'Money Flow & Routers', 'attach_money', 330),
        ('/finance/investor/routers', 'Assigned Routers', 'router', 340)
       ) AS v(route, label, icon, sort_order)
 WHERE NOT EXISTS (SELECT 1 FROM menu_items m WHERE m.route = v.route);

-- 2. Missing per-role rows. Existing rows are preserved untouched (their legacy flags
--    win); only newly inserted rows take the flags listed here.
INSERT INTO role_menu_permissions (role_id, menu_item_id, can_view, can_create, can_edit, can_delete)
SELECT r.idxno, m.idxno, true, v.can_create, v.can_edit, v.can_delete
  FROM (VALUES
        ('01', '/dashboard/overview', true, true, true),
        ('01', '/customers', true, true, true),
        ('01', '/customers/all', true, true, true),
        ('01', '/portal/pppoe', true, true, true),
        ('01', '/network/regions', true, true, true),
        ('01', '/network/locations', true, true, true),
        ('01', '/network/stations', true, true, true),
        ('01', '/network/routers', true, true, true),
        ('01', '/network/routers/onboard', true, true, true),
        ('01', '/network/equipment', true, true, true),
        ('01', '/network/ip-pools', true, true, true),
        ('01', '/network/ip-mappings', true, true, true),
        ('01', '/network/live-sessions', true, true, true),
        ('01', '/communications/bulk-email', true, true, true),
        ('01', '/customers/tickets', true, true, true),
        ('01', '/finance', true, true, true),
        ('01', '/finance/ledger', true, true, true),
        ('01', '/finance/expenses', true, true, true),
        ('01', '/finance/statements', true, true, true),
        ('01', '/finance/vouchers', true, true, true),
        ('01', '/finance/reconciliation', true, true, true),
        ('01', '/finance/billing', true, true, true),
        ('01', '/finance/billing/payments', true, true, true),
        ('01', '/finance/billing/invoices', true, true, true),
        ('01', '/analytics', true, true, true),
        ('01', '/system/companies', true, true, true),
        ('01', '/system/packages', true, true, true),
        ('01', '/system/users', true, true, true),
        ('01', '/system/access', true, true, true),
        ('01', '/system/audit', true, true, true),
        ('01', '/settings/alerts', true, true, true),
        ('02', '/analytics', true, true, true),
        ('02', '/customers', true, true, true),
        ('02', '/customers/all', true, true, true),
        ('02', '/portal/pppoe', true, true, true),
        ('02', '/finance', true, true, true),
        ('02', '/finance/ledger', true, true, true),
        ('02', '/finance/expenses', true, true, true),
        ('02', '/finance/statements', true, true, true),
        ('02', '/finance/vouchers', true, true, true),
        ('02', '/finance/reconciliation', true, true, true),
        ('02', '/finance/billing', true, true, true),
        ('02', '/finance/billing/payments', true, true, true),
        ('02', '/finance/billing/invoices', true, true, true),
        ('02', '/system/packages', true, true, true),
        ('02', '/system/users', false, false, false),
        ('03', '/customers', false, false, false),
        ('03', '/customers/all', false, false, false),
        ('03', '/portal/pppoe', false, false, false),
        ('03', '/network/mikrotik', false, false, false),
        ('03', '/network/equipment', false, false, false),
        ('03', '/network/live-sessions', false, false, false),
        ('03', '/finance/billing/payments', false, false, false),
        ('03', '/system/users', false, false, false),
        ('04', '/finance/investor', false, false, false),
        ('04', '/finance/investor/routers', false, false, false),
        ('05', '/portal/pppoe', false, false, false)
       ) AS v(role_code, route, can_create, can_edit, can_delete)
  JOIN roles r ON r.role_code = v.role_code
  JOIN menu_items m ON m.idxno = (
        SELECT MIN(m2.idxno) FROM menu_items m2
         WHERE m2.route = v.route AND m2.is_active
       )
ON CONFLICT (role_id, menu_item_id) DO NOTHING;

-- 3. SYSADMIN is the platform role: every active menu, all four flags.
INSERT INTO role_menu_permissions (role_id, menu_item_id, can_view, can_create, can_edit, can_delete)
SELECT sr.idxno, m.idxno, true, true, true, true
  FROM roles sr
 CROSS JOIN menu_items m
 WHERE sr.role_code = 'SYSADMIN'
   AND m.is_active
ON CONFLICT (role_id, menu_item_id) DO NOTHING;
