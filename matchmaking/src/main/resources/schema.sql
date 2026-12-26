CREATE TABLE IF NOT EXISTS games (
    id uuid PRIMARY KEY,
    snapshot text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    winner char(1) CHECK (winner IN ('A','B')),
    finished_at timestamptz
);

CREATE TABLE IF NOT EXISTS players (
    id integer GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    rating double precision NOT NULL DEFAULT 1500,
    uncertainty double precision NOT NULL DEFAULT 260,
    ticket uuid,
    joined bigint,
    ping integer CHECK (ping BETWEEN 0 AND 100),
    active_game uuid REFERENCES games(id),
    CHECK (ticket IS NULL OR active_game IS NULL),
    CHECK ((ticket IS NULL) = (joined IS NULL) AND (ticket IS NULL) = (ping IS NULL))
);
CREATE INDEX IF NOT EXISTS players_ticket ON players(ticket) WHERE ticket IS NOT NULL;
CREATE INDEX IF NOT EXISTS players_game ON players(active_game) WHERE active_game IS NOT NULL;
ALTER TABLE players ADD COLUMN IF NOT EXISTS evidence double precision NOT NULL DEFAULT 0;
ALTER TABLE players ADD COLUMN IF NOT EXISTS calibration_games integer NOT NULL DEFAULT 0;

-- Only the initial creation imports tickets from the previous schema.
CREATE TABLE IF NOT EXISTS queue_tickets AS
SELECT ticket AS id, min(joined) AS joined, 0::bigint AS attempted
FROM players WHERE ticket IS NOT NULL GROUP BY ticket;
CREATE UNIQUE INDEX IF NOT EXISTS queue_ticket_id ON queue_tickets(id);
CREATE INDEX IF NOT EXISTS queue_ticket_order ON queue_tickets(attempted, joined, id);

-- Solo players cannot complete a game or change rating while queued. Keep the
-- immutable admission snapshot beside the lock, with null for parties/old rows.
ALTER TABLE queue_tickets
    ADD COLUMN IF NOT EXISTS solo_id integer,
    ADD COLUMN IF NOT EXISTS ping integer,
    ADD COLUMN IF NOT EXISTS rating double precision,
    ADD COLUMN IF NOT EXISTS uncertainty double precision,
    ADD COLUMN IF NOT EXISTS evidence double precision,
    ADD COLUMN IF NOT EXISTS calibration_games integer;
CREATE INDEX IF NOT EXISTS games_recent ON games(created_at DESC,id);

CREATE TABLE IF NOT EXISTS party_history (
    roster text PRIMARY KEY,
    games integer NOT NULL CHECK (games>0),
    bonus double precision NOT NULL CHECK (bonus BETWEEN -60 AND 90)
);
ALTER TABLE games ADD COLUMN IF NOT EXISTS telemetry jsonb;
ALTER TABLE players ADD COLUMN IF NOT EXISTS perfect_streak smallint NOT NULL DEFAULT 0
    CHECK (perfect_streak BETWEEN 0 AND 3);
ALTER TABLE players ADD COLUMN IF NOT EXISTS report_risk double precision NOT NULL DEFAULT 0
    CHECK (report_risk BETWEEN 0 AND 1);
