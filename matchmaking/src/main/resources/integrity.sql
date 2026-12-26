CREATE TABLE IF NOT EXISTS integrity_profiles (
    player_id integer PRIMARY KEY REFERENCES players(id),
    latest_game uuid NOT NULL REFERENCES games(id),
    history jsonb NOT NULL CHECK (jsonb_typeof(history)='array' AND jsonb_array_length(history) BETWEEN 1 AND 24),
    assessment jsonb NOT NULL,
    score smallint NOT NULL CHECK (score BETWEEN 0 AND 100),
    pending boolean NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS integrity_pending ON integrity_profiles(player_id) WHERE pending;
CREATE TABLE IF NOT EXISTS integrity_reviews (
    player_id integer NOT NULL REFERENCES players(id),
    game_id uuid NOT NULL REFERENCES games(id),
    decision text NOT NULL CHECK (decision IN ('DISMISSED','ESCALATED')),
    note text NOT NULL CHECK (length(note) BETWEEN 1 AND 500),
    assessment jsonb NOT NULL,
    reviewed_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(player_id,game_id)
);
CREATE INDEX IF NOT EXISTS integrity_audit ON integrity_reviews(player_id,reviewed_at DESC);
