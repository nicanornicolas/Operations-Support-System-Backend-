-- =============================================================================
-- RB-5 — Network Partner (investor) surface catalog seed.
--
-- Role 04 keeps /routers and /revenue (OQ-V1 resolved: full summary, including the
-- maintenance fee and net payout). /agreements and /billing-snapshots are now
-- platform-admin-only via @PreAuthorize, so no 04 row is seeded for them.
--
-- The primary investor menu row is pre-seeded by V2026092904 with menu_id
-- `MENU-FINANCE-INVESTOR` (so V2026100303 skips that route and V2026100304 keeps the
-- key as `MENU-FINANCE-INVESTOR`); the routers route is inserted by V2026100303 with
-- menu_id `nav-finance_investor_routers`. This seeds the 04 can_view rows that
-- V2026100306 explicitly deferred. Additive; ON CONFLICT leaves any existing row.
--
-- Do NOT edit V2026092904/3004/3005/2026100201/2026100301/0302/0303/0304/0305/0306/0307.
-- =============================================================================

INSERT INTO role_menu_permissions (role_id, menu_item_id, can_view, can_create, can_edit, can_delete)
SELECT r.idxno, m.idxno, true, false, false, false
  FROM (VALUES
        ('04', 'MENU-FINANCE-INVESTOR'),
        ('04', 'nav-finance_investor_routers')
       ) AS v(role_code, permission_key)
  JOIN roles r ON r.role_code = v.role_code
  JOIN menu_items m ON m.permission_key = v.permission_key
ON CONFLICT (role_id, menu_item_id) DO UPDATE SET can_view = true;
