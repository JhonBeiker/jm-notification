-- JMN-12: Webhooks salientes (callbacks de entrega) para envios asincronos

ALTER TABLE api_clients ADD COLUMN IF NOT EXISTS webhook_url VARCHAR(512);
ALTER TABLE api_clients ADD COLUMN IF NOT EXISTS webhook_secret VARCHAR(512);

ALTER TABLE notifications ADD COLUMN IF NOT EXISTS callback_url VARCHAR(512);
ALTER TABLE notifications ADD COLUMN IF NOT EXISTS callback_secret VARCHAR(512);
