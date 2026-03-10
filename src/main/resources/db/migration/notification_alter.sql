ALTER TABLE notification_providers 
ADD CONSTRAINT uq_notification_providers_from_email UNIQUE (from_email);