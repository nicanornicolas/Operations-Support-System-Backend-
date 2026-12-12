-- Payment account seeding for multi-tenant M-Pesa
-- NOTE: This must be run via Spring Boot CommandLineRunner or admin UI
-- to use AesEncryptionUtil for encrypted fields.
-- The encrypted values below are PLACEHOLDERS - replace with actual encrypted values.

-- Bedak (CMP-BDK-001) - Shortcode 4328053
INSERT INTO payment_accounts (id, company_id, provider, account_type, short_code, 
    encrypted_consumer_key, encrypted_consumer_secret, encrypted_passkey, 
    is_default, is_active, created_at, updated_at)
VALUES (gen_random_uuid(), (SELECT id FROM companies WHERE code = 'CMP-BDK-001'),
    'MPESA', 'PAYBILL', '4328053',
    '<encrypted_consumer_key>', '<encrypted_consumer_secret>', '<encrypted_passkey>',
    true, true, NOW(), NOW())
ON CONFLICT DO NOTHING;

-- Adrinold (CMP-ADR-001) - Shortcode 4327155
INSERT INTO payment_accounts (id, company_id, provider, account_type, short_code,
    encrypted_consumer_key, encrypted_consumer_secret, encrypted_passkey,
    is_default, is_active, created_at, updated_at)
VALUES (gen_random_uuid(), (SELECT id FROM companies WHERE code = 'CMP-ADR-001'),
    'MPESA', 'PAYBILL', '4327155',
    '<encrypted_consumer_key>', '<encrypted_consumer_secret>', '<encrypted_passkey>',
    true, true, NOW(), NOW())
ON CONFLICT DO NOTHING;