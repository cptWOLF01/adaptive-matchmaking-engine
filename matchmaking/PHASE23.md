# Phases 21–23

Use JDK 21, Maven, modern Node.js and Docker Compose in this directory. The phase23 server includes the previous ranked and integrity features. The sharded launcher provides the dashboard and redundant services. Stop older launchers before upgrading. The example uses six JVMs per partition. Check available RAM before starting all partitions.

```powershell
docker compose --profile phase14 up -d --wait
mvn -Pphase23 "-Dbackend=true" "-Dtest=RegionalApiTest,RankedApiTest,FairTeamsTest,IntegrityApiTest,IntegrityTest,EngineTest" package
node --test phase14.test.mjs phase23.test.mjs
$env:MM_TELEMETRY_KEY = [guid]::NewGuid().ToString("N")
$env:MM_INTEGRITY_KEY = [guid]::NewGuid().ToString("N")
$env:MM_RANKED_KEY = [guid]::NewGuid().ToString("N")
$env:MM_OPS_KEY = [guid]::NewGuid().ToString("N")
node phase23-server.mjs plan
node phase23-server.mjs init
node phase23-server.mjs serve
```

Keep these temporary local secrets separate. Preserve the operations key before starting the foreground launcher. The default [manifest](phase23.json) uses the earlier local ranked and casual partitions. Specify a different manifest after plan, init or serve. For single-process development use `java -jar target/engine-phase23.jar --spring.profiles.active=phase23 --mm.sites=local,east,west` instead of the launcher. This serves ranked APIs without the separate dashboard or replica supervision.

## Phase 21 — regional matchmaking

Use one shared player namespace and queue for each population that can match together. For example, both east and west clients can register in /local/ranked. Sites name eligible game-server locations. The first site is the home of legacy single-ping tickets. Keep its identity stable while those tickets exist. Each partition accepts 1–8 distinct sites. Different partition IDs remain isolated, even when player numbers coincide.

In a second terminal with automatic workers running, try this small functional example.

```powershell
$api = "http://127.0.0.1:8091/local/ranked/api"
$players = 1..10 | ForEach-Object { Invoke-RestMethod "$api/players" -Method Post }
foreach ($i in 0..9) {
    $rtt = if ($i -lt 5) { @{east=12; west=90; local=45} } else { @{east=88; west=10; local=45} }
    $body = ConvertTo-Json -InputObject @(@{id=$players[$i].id; latency=$rtt}) -Depth 4
    Invoke-RestMethod "$api/queue/regions" -Method Post -ContentType application/json -Body $body
}
$player = Invoke-RestMethod "$api/players/$($players[0].id)"
if ($player.activeGame) { Invoke-RestMethod "$api/matches/$($player.activeGame)/location" }
```

Repeat the last two lines if workers have not reserved the match yet. In an otherwise empty queue expect local at 45 ms. For parties send 1–5 members in one array. Supply measured round trips in integer milliseconds. Omitted sites are unavailable. All members must have a common site at or below 100 ms. Cancel through the existing DELETE queue route and requeue to refresh measurements.

For each configured site the worker evaluates eligible whole parties with the existing competitive matcher. It prioritizes the oldest ticket represented, then lower worst ping, lower total ping and closer win odds. A ticket can be reserved only once. The selected site and ping summary persist with the game. The queue response shows provisional pings. The game snapshot contains the final pings. Measurements are supplied by callers. No game server is provisioned, and there is no automatic account migration or cross-database merging.

## Phase 22 — live operations

Open [the local dashboard](http://127.0.0.1:8093/) and enter MM_OPS_KEY. The dashboard keeps the key in page memory. GET /metrics on port 8093 uses X-Ops-Key and returns up to 60 samples per partition. The collector waits five seconds between rounds. Restarting the launcher clears history. The application gateways do not expose the internal metrics routes.

The page shows replica health, queue tickets and oldest age, active games, completions in the past minute, database query time, database connections and worker failures. The site table covers the last five minutes. P95 refers to the worst player RTT per match. Alerts include missing or stale samples, degraded replicas, cache failure, increasing worker failures, waits of at least 60 seconds and connection use of at least 85%. Connection counts are database-wide. Keep the local management ports private.

## Phase 23 — availability and recovery

Both loopback gateways (8091 and 8092) can reach two instances of each role. Readiness checks validate database access, schema, queue, role and worker count. Exited processes restart with backoff. Unhealthy instances are bypassed on subsequent requests. With no healthy replica the affected route returns 503. No in-flight mutation is automatically replayed. Check player or game state before retrying ambiguous writes. Redis is a cache. Workers reconcile it from PostgreSQL.

For a small recovery exercise with the db and redis Compose services available, run `node phase23-drill.mjs`. This initializes an isolated ranked database, backs up a synthetic player, restores into a second fresh database, verifies the row and checks corruption rejection. It removes the temporary databases on success. Its disposable backup under target ends intentionally corrupted.

### Back up and recover a deployment

Stop all writers and maintenance processes for the duration of the backup. Use a new private directory outside the repository. Keep an independently protected copy off the host. This is a full logical dump of each configured database, including unrelated schemas in the same database. Use dedicated databases. The backups contain sensitive player and review data. Checksums detect accidental corruption and do not authenticate archives.

```powershell
$backup = Join-Path $HOME "matchmaking-backup-$(Get-Date -Format yyyyMMddHHmmss)"
node phase23-recovery.mjs backup $backup phase23.json
node phase23-recovery.mjs verify $backup
```

Only restore trusted backups. On the recovery host start Compose and keep the original writers stopped. Choose a fresh database name under recovery_ with 1–32 lowercase letters, digits or underscores after the prefix.

```powershell
node phase23-recovery.mjs restore $backup recovery_dr01
if ($LASTEXITCODE) { throw "Recovery failed. Do not switch traffic." }
$env:MM_RECOVERY_DB = "recovery_dr01"
node phase23-server.mjs status "$backup/manifest.json"
node phase23-server.mjs serve "$backup/manifest.json"
```

Restore checks archive hashes before creating databases, refuses existing names, uses one transaction per shard and verifies placement, lanes, tickets, active assignments and key row counts. A failed restore can leave partial recovery databases. Investigate before retrying with a new name. Keep the selected database setting for all subsequent maintenance and restarts. To return to the original database stop the recovered services first and remove MM_RECOVERY_DB only after reconciling any divergent writes. Never run both deployments against the same Redis keys concurrently.

Application redundancy is local. Both listeners share a supervisor and each shard has a single PostgreSQL primary. Host loss and database loss require operator recovery. Writes after the last backup are outside this recovery mechanism. No recovery-time or throughput guarantee has been measured.
