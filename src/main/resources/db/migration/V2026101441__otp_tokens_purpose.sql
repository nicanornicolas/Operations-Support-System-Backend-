-- A sign-in code and a password-reset code are kept apart, so that one can never be used as the other.
-- Existing rows are password-reset codes (the System Admin sign-in code has been switched off in code).
ALTER TABLE public.otp_tokens ADD COLUMN IF NOT EXISTS purpose varchar(20) NOT NULL DEFAULT 'PASSWORD_RESET';
CREATE INDEX IF NOT EXISTS idx_otp_tokens_email_purpose ON public.otp_tokens (email, purpose, created_at DESC);
