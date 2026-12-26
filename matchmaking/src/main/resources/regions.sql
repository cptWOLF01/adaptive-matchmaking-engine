ALTER TABLE queue_tickets ADD COLUMN IF NOT EXISTS probes jsonb;
ALTER TABLE games ADD COLUMN IF NOT EXISTS site text;
ALTER TABLE games ADD COLUMN IF NOT EXISTS worst_ping integer;
ALTER TABLE games ADD COLUMN IF NOT EXISTS average_ping float8;
CREATE INDEX IF NOT EXISTS live_games ON games(created_at) WHERE finished_at IS NULL;
CREATE INDEX IF NOT EXISTS recent_results ON games(finished_at);
