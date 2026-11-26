-- Override support: record stores the reason and failed checks for APPROVED_OVERRIDE rows.
-- Project stores whether operators (non-admins) may use the override flag.
ALTER TABLE record ADD COLUMN IF NOT EXISTS override_reason TEXT;
ALTER TABLE record ADD COLUMN IF NOT EXISTS override_failed_checks_json TEXT;
ALTER TABLE project ADD COLUMN IF NOT EXISTS allow_override BOOLEAN NOT NULL DEFAULT FALSE;
