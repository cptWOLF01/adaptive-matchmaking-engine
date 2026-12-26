-- Local legacy public schema only. Run from migrations through psql.
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL search_path = public, pg_catalog;
SET LOCAL lock_timeout = '2s';
SET LOCAL statement_timeout = '10s';
LOCK TABLE public.games, public.players, public.queue_tickets IN ACCESS EXCLUSIVE MODE;
DO $$
BEGIN
  IF EXISTS (SELECT FROM players WHERE ticket IS NOT NULL OR active_game IS NOT NULL)
     OR EXISTS (SELECT FROM queue_tickets)
     OR EXISTS (SELECT FROM games WHERE finished_at IS NULL)
  THEN RAISE EXCEPTION 'Drain local games and queue before migration'; END IF;
END $$;
CREATE TEMP TABLE original_players ON COMMIT DROP AS SELECT * FROM players;
CREATE TEMP TABLE original_games ON COMMIT DROP AS SELECT * FROM games;
\ir ../src/main/resources/schema.sql
DO $$
BEGIN
  IF (SELECT count(*) FROM players) <> (SELECT count(*) FROM original_players)
     OR (SELECT count(*) FROM games) <> (SELECT count(*) FROM original_games)
     OR EXISTS (SELECT FROM original_players o LEFT JOIN players p USING(id)
                WHERE p.id IS NULL OR NOT (to_jsonb(p) @> to_jsonb(o)))
     OR EXISTS (SELECT FROM original_games o LEFT JOIN games g USING(id)
                WHERE g.id IS NULL OR NOT (to_jsonb(g) @> to_jsonb(o)))
     OR EXISTS (SELECT FROM queue_tickets)
  THEN RAISE EXCEPTION 'Unexpected change to existing data'; END IF;
  PERFORM perfect_streak,report_risk,evidence,calibration_games FROM players LIMIT 0;
  PERFORM telemetry FROM games LIMIT 0;
  PERFORM roster,games,bonus FROM party_history LIMIT 0;
  IF NOT EXISTS (SELECT FROM pg_index WHERE indexrelid='public.queue_ticket_order'::regclass
                 AND indisvalid AND indrelid='public.queue_tickets'::regclass)
  THEN RAISE EXCEPTION 'Missing valid queue order index'; END IF;
END $$;
SET LOCAL enable_seqscan=off;
EXPLAIN SELECT id,joined,solo_id,ping,rating,uncertainty,evidence,calibration_games
FROM queue_tickets ORDER BY attempted,joined,id LIMIT 100 FOR UPDATE SKIP LOCKED;
COMMIT;
