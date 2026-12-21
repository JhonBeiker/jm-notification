-- Asegura las columnas de PR #14 (idempotency_key, version) en entornos que hicieron
-- baseline de Flyway en V1 sobre una BD previa a PR #14 (compatible con PostgreSQL y H2 2.x).
ALTER TABLE notifications
    ADD COLUMN IF NOT EXISTS idempotency_key VARCHAR(128);

ALTER TABLE notifications
    ADD COLUMN IF NOT EXISTS version BIGINT DEFAULT 0;

UPDATE notifications
SET version = 0
WHERE version IS NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uk_notification_company_idempotency_key
    ON notifications (company_id, idempotency_key);
