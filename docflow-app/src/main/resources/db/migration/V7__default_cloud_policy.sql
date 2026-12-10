-- R1: cloudPolicy is no longer user-selectable; default to 'static'.
-- Migrate any existing 'local' projects to the new default.
UPDATE project SET cloud_policy = 'static' WHERE cloud_policy = 'local';
UPDATE project SET cloud_policy = 'static' WHERE cloud_policy = 'claude';

-- Ensure future rows also default to 'static'
ALTER TABLE project ALTER COLUMN cloud_policy SET DEFAULT 'static';
