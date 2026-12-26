-- Run in psql with the transaction search path set to one trusted partition.
-- One compact JSON object per line, ordered by completion.
SELECT json_build_object('game',id,'finishedAt',to_char(finished_at AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
    'teams',snapshot::json,'winner',winner,'stats',telemetry)::text
FROM games
WHERE finished_at IS NOT NULL AND winner IS NOT NULL AND telemetry IS NOT NULL
ORDER BY finished_at,id;
