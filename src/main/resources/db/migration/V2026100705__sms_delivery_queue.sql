-- SMS becomes real: sms_messages is the outbound queue and the delivery record.
--
-- Until now a row was written with status SENT while nothing left the server
-- (SmsService only logged). From this release a row is written QUEUED and the
-- dispatcher moves it to SENT or FAILED with the provider's own answer.
--
-- Status values: QUEUED -> SENDING -> SENT | FAILED; EXPIRED = never sent because
-- it waited too long (sending switched off, or the provider was down). Existing
-- rows keep SENT and are never picked up: the dispatcher only reads QUEUED.

ALTER TABLE sms_messages ADD COLUMN IF NOT EXISTS attempts            INTEGER NOT NULL DEFAULT 0;
ALTER TABLE sms_messages ADD COLUMN IF NOT EXISTS next_attempt_at     TIMESTAMP WITH TIME ZONE;
ALTER TABLE sms_messages ADD COLUMN IF NOT EXISTS processed_at        TIMESTAMP WITH TIME ZONE;
ALTER TABLE sms_messages ADD COLUMN IF NOT EXISTS provider_message_id VARCHAR(100);
ALTER TABLE sms_messages ADD COLUMN IF NOT EXISTS provider_status     VARCHAR(60);
ALTER TABLE sms_messages ADD COLUMN IF NOT EXISTS provider_cost       VARCHAR(40);
ALTER TABLE sms_messages ADD COLUMN IF NOT EXISTS last_error          VARCHAR(500);

-- Stops the same message going to the same person twice (e.g. one outage SMS per
-- phone number per outage). NULL = no rule; several NULLs never collide.
ALTER TABLE sms_messages ADD COLUMN IF NOT EXISTS dedupe_key          VARCHAR(160);

CREATE UNIQUE INDEX IF NOT EXISTS uq_sms_messages_dedupe
    ON sms_messages (tenant_id, dedupe_key)
    WHERE dedupe_key IS NOT NULL;

-- The dispatcher's read: due, queued, oldest first.
CREATE INDEX IF NOT EXISTS idx_sms_messages_queue
    ON sms_messages (id)
    WHERE status = 'QUEUED';
