-- ============================================================
-- IBS - Internet Billing System
-- V2 Menu Items Seed Data
-- ============================================================

-- Disable FK check to allow parent_id = 0 for top-level menus
ALTER TABLE public.menu_items DISABLE TRIGGER ALL;

INSERT INTO menu_items (idxno, parent_id, menu_id, label, route, icon, sort_order, is_active) VALUES
(1,  0, '01', 'Dashboard',                   '/dashboard',             'dashboard',        1, true),
(2,  0, '02', 'Customer Subscriptions',      '/customers',             'people',           2, true),
(3,  0, '03', 'Finance',                     '/finance',               'attach_money',     3, true),
(4,  0, '04', 'Alerts and Notifications',    '/alerts',                'notifications',    4, true),
(5,  0, '05', 'My Network Devices',          '/network',               'router',           5, true),
(6,  0, '06', 'User Portal',                 '/portal',                'person',           6, true),
(7,  0, '07', 'Payment Integrations',        '/payments/integrations', 'payment',          7, true),
(8,  0, '08', 'System Setup',                '/system',                'settings',         8, true),
(9,  0, '09', 'Reporting and Analytics',     '/reports',               'bar_chart',        9, true),
(10, 1, '10', 'Admin Dashboard',             '/dashboard/admin',       'admin_panel_settings', 1, true),
(11, 1, '11', 'Staff Dashboard',             '/dashboard/staff',       'badge',                2, true),
(12, 1, '12', 'Customer Dashboard',          '/dashboard/customer',    'person',               3, true),
(13, 1, '13', 'Management Dashboard',        '/dashboard/management',  'leaderboard',          4, true),
(14, 2, '14', 'Active Customers',            '/customers/active',      'check_circle',     1, true),
(15, 2, '15', 'All Customers',               '/customers/all',         'group',            2, true),
(16, 2, '16', 'IP Bindings',                 '/customers/bindings',    'lan',              3, true),
(17, 2, '17', 'Prospects',                   '/customers/prospects',   'person_search',    4, true),
(18, 2, '18', 'Support Tickets',             '/customers/tickets',     'support_agent',    5, true),
(19, 3, '19', 'Plans & Packages',            '/finance/packages',      'inventory',           1, true),
(20, 3, '20', 'Transactions & Payments',     '/finance/transactions',  'receipt_long',        2, true),
(21, 3, '21', 'Tokens & Prepaid Vouchers',   '/finance/vouchers',      'confirmation_number', 3, true),
(22, 3, '22', 'Billing Records',             '/finance/billing',       'description',         4, true),
(23, 4, '23', 'SMS Alerts',                  '/alerts/sms',            'sms',              1, true),
(24, 4, '24', 'Emails',                      '/alerts/email',          'email',            2, true),
(25, 4, '25', 'Broadcasts',                  '/alerts/broadcasts',     'campaign',         3, true),
(26, 5, '26', 'Mikrotik Devices',            '/network/mikrotik',      'dns',              1, true),
(27, 5, '27', 'Network Equipment',           '/network/equipment',     'device_hub',       2, true),
(28, 6, '28', 'PPPoE Subscribers',           '/portal/pppoe',          'wifi',             1, true),
(29, 6, '29', 'One-time Purchase',           '/portal/onetime',        'shopping_cart',    2, true),
(30, 6, '30', 'Make Payments',               '/portal/pay',            'payments',         3, true),
(31, 6, '31', 'Subscription Renewal',        '/portal/renew',          'autorenew',        4, true),
(32, 7, '32', 'M-Pesa & Airtel',             '/payments/mobile',       'phone_android',    1, true),
(33, 8, '33', 'Internet Packages',           '/system/packages',       'speed',            1, true),
(34, 8, '34', 'Roles & Menu Access',         '/system/access',         'lock',             2, true),
(35, 8, '35', 'Audit Logs',                  '/system/audit',          'history',          3, true),
(35, 8, '36', 'System Users',                  '/system/users',         'users',          3, true),
(36, 9, '37', 'Internet Usage Per Package',  '/reports/usage',         'data_usage',       1, true),
(37, 9, '38', 'Revenue Reports',             '/reports/revenue',       'trending_up',      2, true),
(38, 9, '39', 'Income Reports',              '/reports/income',        'account_balance',  3, true),
(39, 9, '40', 'Peak Hours Analytics',        '/reports/peak-hours',    'schedule',         4, true)
ON CONFLICT (idxno) DO NOTHING;   -- ✅ skips rows that already exist

-- Re-enable FK check
ALTER TABLE public.menu_items ENABLE TRIGGER ALL;

-- Reset sequence safely
SELECT setval('menu_items_idxno_seq', (SELECT MAX(idxno) FROM menu_items));