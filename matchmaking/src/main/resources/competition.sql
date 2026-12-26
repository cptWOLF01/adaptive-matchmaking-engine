CREATE TABLE IF NOT EXISTS ranked_seasons (
 id integer PRIMARY KEY, started_at timestamptz NOT NULL DEFAULT clock_timestamp(), ended_at timestamptz
);
INSERT INTO ranked_seasons(id) VALUES (1) ON CONFLICT DO NOTHING;
CREATE TABLE IF NOT EXISTS competition_policy (
 singleton boolean PRIMARY KEY CHECK(singleton), season integer REFERENCES ranked_seasons NOT NULL,
 revision integer NOT NULL, percent integer NOT NULL CHECK(percent IN (-1,0,5,25,50,100))
);
INSERT INTO competition_policy VALUES(true,1,1,0) ON CONFLICT DO NOTHING;
CREATE TABLE IF NOT EXISTS rollout_history (
 revision integer PRIMARY KEY, percent integer NOT NULL, changed_at timestamptz DEFAULT clock_timestamp()
);
INSERT INTO rollout_history(revision,percent) VALUES(1,0) ON CONFLICT DO NOTHING;
CREATE TABLE IF NOT EXISTS ranked_matches (
 game uuid PRIMARY KEY REFERENCES games, season integer NOT NULL REFERENCES ranked_seasons,
 revision integer NOT NULL REFERENCES rollout_history, bucket integer NOT NULL CHECK(bucket BETWEEN 0 AND 99),
 applied boolean NOT NULL, baseline integer, candidate integer, base_gap float8, candidate_gap float8,
 finished boolean NOT NULL DEFAULT false, prediction_error float8
);
CREATE INDEX IF NOT EXISTS rollout_samples ON ranked_matches(revision);
CREATE INDEX IF NOT EXISTS season_open ON ranked_matches(season) WHERE NOT finished;
CREATE TABLE IF NOT EXISTS standings (
 season integer REFERENCES ranked_seasons, player integer REFERENCES players,
 games integer NOT NULL, wins integer NOT NULL, points integer NOT NULL,
 PRIMARY KEY(season,player)
);
CREATE INDEX IF NOT EXISTS ranked_board ON standings(season,points DESC,player) WHERE games>=5;
