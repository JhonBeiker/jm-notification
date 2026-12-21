-- Columna para registrar la ultima sincronizacion exitosa Stage -> Prod
-- sin alterar updated_at (compatible con PostgreSQL y H2 2.x).
ALTER TABLE email_templates
    ADD COLUMN IF NOT EXISTS last_synced_at TIMESTAMP WITH TIME ZONE;
