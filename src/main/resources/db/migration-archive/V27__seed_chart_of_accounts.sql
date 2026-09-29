-- =============================================================================
-- Migration: V27__seed_chart_of_accounts.sql
-- Description: Pre-seeds canonical GAAP Chart of Accounts (Assets 1000, 
--              Liabilities 2000, Equity 3000, Income 4000, Cost of Service 5000,
--              Operating Expenses 6000, Investor Charges 7000) alongside
--              legacy string aliases for backward compatibility with existing code.
-- Author: Network Software Architect
-- =============================================================================

-- Idempotent inserts: ON CONFLICT (code) DO NOTHING

-- 1000 ASSETS
INSERT INTO chart_of_accounts (id, code, name, type, parent_code) VALUES
    (gen_random_uuid(), '1000', 'ASSETS', 'ASSET', NULL),
    (gen_random_uuid(), '1100', 'Cash & Cash Equivalents', 'ASSET', '1000'),
    (gen_random_uuid(), '1110', 'M-Pesa Clearing Account', 'ASSET', '1100'),
    (gen_random_uuid(), '1120', 'Bank Settlement Account', 'ASSET', '1100'),
    (gen_random_uuid(), '1130', 'Petty Cash / Till', 'ASSET', '1100'),
    (gen_random_uuid(), '1200', 'Accounts Receivable', 'ASSET', '1000'),
    
    -- Legacy Aliases for existing Java AccountingService references
    (gen_random_uuid(), 'M_PESA_RECEIVABLE', 'M-Pesa Clearing Alias', 'ASSET', '1110')
ON CONFLICT (code) DO NOTHING;

-- 2000 LIABILITIES
INSERT INTO chart_of_accounts (id, code, name, type, parent_code) VALUES
    (gen_random_uuid(), '2000', 'LIABILITIES', 'LIABILITY', NULL),
    (gen_random_uuid(), '2100', 'Accounts Payable', 'LIABILITY', '2000'),
    (gen_random_uuid(), '2200', 'Deferred Revenue', 'LIABILITY', '2000'),
    (gen_random_uuid(), '2300', 'Investor Payable', 'LIABILITY', '2000'),

    -- Legacy Alias
    (gen_random_uuid(), 'M_PESA_SETTLEMENT', 'M-Pesa Settlement Alias', 'LIABILITY', '2100')
ON CONFLICT (code) DO NOTHING;

-- 3000 EQUITY
INSERT INTO chart_of_accounts (id, code, name, type, parent_code) VALUES
    (gen_random_uuid(), '3000', 'EQUITY', 'EQUITY', NULL),
    (gen_random_uuid(), '3100', 'Retained Earnings / Capital', 'EQUITY', '3000')
ON CONFLICT (code) DO NOTHING;

-- 4000 INCOME / REVENUE
INSERT INTO chart_of_accounts (id, code, name, type, parent_code) VALUES
    (gen_random_uuid(), '4000', 'REVENUE', 'INCOME', NULL),
    (gen_random_uuid(), '4100', 'Hotspot Revenue', 'INCOME', '4000'),
    (gen_random_uuid(), '4110', 'Hotspot Time Packages', 'INCOME', '4100'),
    (gen_random_uuid(), '4120', 'Hotspot Data Packages', 'INCOME', '4100'),
    (gen_random_uuid(), '4130', 'Hotspot TV / Streaming Packages', 'INCOME', '4100'),
    (gen_random_uuid(), '4200', 'PPPoE Revenue', 'INCOME', '4000'),
    (gen_random_uuid(), '4210', 'Residential PPPoE', 'INCOME', '4200'),
    (gen_random_uuid(), '4220', 'Business PPPoE', 'INCOME', '4200'),
    (gen_random_uuid(), '4230', 'Enterprise PPPoE', 'INCOME', '4200'),
    (gen_random_uuid(), '4300', 'Installation & Setup Revenue', 'INCOME', '4000'),
    (gen_random_uuid(), '4400', 'Refund Revenue', 'INCOME', '4000'),
    (gen_random_uuid(), '4900', 'Service Credits / Disruption Reversals', 'INCOME', '4000'),

    -- Legacy Aliases
    (gen_random_uuid(), 'HOTSPOT_REVENUE', 'Hotspot Revenue Alias', 'INCOME', '4100'),
    (gen_random_uuid(), 'PPPOE_REVENUE', 'PPPoE Revenue Alias', 'INCOME', '4200'),
    (gen_random_uuid(), 'REFUND_REVENUE', 'Refund Revenue Alias', 'INCOME', '4400')
ON CONFLICT (code) DO NOTHING;

-- 5000 COST OF SERVICE (Direct Network Costs)
INSERT INTO chart_of_accounts (id, code, name, type, parent_code) VALUES
    (gen_random_uuid(), '5000', 'COST OF SERVICE', 'EXPENSE', NULL),
    (gen_random_uuid(), '5100', 'Upstream Bandwidth Transit', 'EXPENSE', '5000'),
    (gen_random_uuid(), '5200', 'Power & Generator Fuel', 'EXPENSE', '5000'),
    (gen_random_uuid(), '5300', 'Tower Site Rent', 'EXPENSE', '5000'),

    -- Legacy Alias
    (gen_random_uuid(), 'BANDWIDTH_COST', 'Bandwidth Cost Alias', 'EXPENSE', '5100')
ON CONFLICT (code) DO NOTHING;

-- 6000 OPERATING EXPENSES
INSERT INTO chart_of_accounts (id, code, name, type, parent_code) VALUES
    (gen_random_uuid(), '6000', 'OPERATING EXPENSES', 'EXPENSE', NULL),
    (gen_random_uuid(), '6100', 'Office Rent & Utilities', 'EXPENSE', '6000'),
    (gen_random_uuid(), '6200', 'Staff Salaries & Commissions', 'EXPENSE', '6000'),
    (gen_random_uuid(), '6300', 'SMS & Email Gateway Charges', 'EXPENSE', '6000'),
    (gen_random_uuid(), '6400', 'Repair & Maintenance Expenses', 'EXPENSE', '6000'),
    (gen_random_uuid(), '6500', 'Write-Off Expense', 'EXPENSE', '6000'),

    -- Legacy Aliases
    (gen_random_uuid(), 'OPERATING_EXPENSE', 'Operating Expense Alias', 'EXPENSE', '6100'),
    (gen_random_uuid(), 'WRITE_OFF_EXPENSE', 'Write-Off Expense Alias', 'EXPENSE', '6500')
ON CONFLICT (code) DO NOTHING;

-- 7000 INVESTOR / PARTNER CHARGES
INSERT INTO chart_of_accounts (id, code, name, type, parent_code) VALUES
    (gen_random_uuid(), '7000', 'INVESTOR CHARGES', 'EXPENSE', NULL),
    (gen_random_uuid(), '7100', 'Investor Maintenance Obligations', 'EXPENSE', '7000'),
    (gen_random_uuid(), '7110', 'Hotspot 3% Device Maintenance Fee', 'EXPENSE', '7100'),
    (gen_random_uuid(), '7120', 'PPPoE KSh25 Subscriber Fee', 'EXPENSE', '7100')
ON CONFLICT (code) DO NOTHING;
