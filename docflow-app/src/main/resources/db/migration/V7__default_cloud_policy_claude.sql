-- R1: cloudPolicy is no longer user-selectable; every project uses Claude.
-- Migrate any existing "local" projects to "claude".
UPDATE project SET cloud_policy = 'claude' WHERE cloud_policy = 'local';

-- Ensure future rows also default to 'claude'
ALTER TABLE project ALTER COLUMN cloud_policy SET DEFAULT 'claude';
