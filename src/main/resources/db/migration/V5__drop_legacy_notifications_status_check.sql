-- Elimina el check constraint heredado de Hibernate (ddl-auto: update) creado antes de
-- añadir los estados QUEUED y PROCESSING a NotificationStatus (compatible con PostgreSQL y H2 2.x).
ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS notifications_status_check;
