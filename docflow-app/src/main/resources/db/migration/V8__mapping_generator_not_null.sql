-- R7: generator must never be null; backfill historical rows.
UPDATE mapping SET generator = 'inconnu' WHERE generator IS NULL;
ALTER TABLE mapping ALTER COLUMN generator SET DEFAULT 'inconnu';
ALTER TABLE mapping ALTER COLUMN generator SET NOT NULL;
