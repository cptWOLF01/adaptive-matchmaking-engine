# Phase 25 frozen staging candidate

No deployment or traffic change. The existing profiled engine and rating policy are frozen. This release updates the migration record and documentation. Its application JAR matches the profiled build.

## Local database verification

The local Docker matchmaking database public schema was backed up before changes. A disposable database restored the backup, applied the canonical schema twice, and passed a synthetic solo ticket insert and worker read inside a rolled-back transaction. The rehearsal database was removed.

The local migration required an empty queue and no active games. The transaction used a two-second lock timeout, a ten-second statement timeout and pre-commit checks of all original player and game columns. Independent post-commit comparisons preserved 20 players and two finished games. Zero pending tickets. Six solo snapshot columns, game telemetry, player report history fields and party_history are present. Existing players have neutral report defaults. The actual worker SELECT succeeded. With sequential scans disabled as in the worker, EXPLAIN used queue_ticket_order.

The local backup is outside both archives under work/legacy-public-verified/public.dump. SHA-256 a426a4041e8fa87e85f9bd4d2e909667fc931d421adf9c54c957dbf0c72d3ce8. Keep it private. Restore into a new isolated database with an empty public namespace removed before pg_restore. Compare data before any cutover. Do not overwrite a live database.

The source migration scripts are specific to this legacy local public schema. They are not initialization instructions for a production shard. Validate each target separately. Full staging topology, operational recovery, real-player validation, security provisioning and capacity remain pending. No automated promotion.
