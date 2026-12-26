# Phases 24–25

The release runs on one trusted host behind a game backend. Both gateways and the operations listener bind to loopback. Keep all credentials out of game clients. The calling backend must authenticate players, verify ownership and party consent, and authorize which partitions they may use. Each service credential covers all configured partitions. Use a protected network and authenticated encrypted transport if crossing a host boundary. No public ingress is included.

## Phase 24 — access policy

Use independent random secrets of 32–128 ASCII letters, digits, underscores or hyphens. Supply them through a secret manager or process environment. Do not place secrets in the manifest or command arguments.

| Environment variable | Request header | Scope | Requests per second |
| --- | --- | --- | --- |
| MM_BACKEND_KEY | X-Backend-Key | Player creation and lookup, queue submission and cancellation, individual game and location reads, public ladder reads | 300 |
| MM_TELEMETRY_KEY | X-Game-Key | Match telemetry | 150 |
| MM_INTEGRITY_KEY | X-Integrity-Key | Integrity cases and reviews | 20 |
| MM_RANKED_KEY | X-Ranked-Key | Rollout management and season rotation | 10 |
| MM_OPS_KEY | X-Ops-Key | Worker status and local operations dashboard | 10 for worker status |
| SPRING_DATASOURCE_PASSWORD | None | PostgreSQL password for the matchmaking user | — |

Buckets are shared by both gateway listeners within the supervisor. Each permits two seconds of burst capacity. A solo batch costs 32 tokens. HTTP 429 includes Retry-After. Invalid credentials return 403 and excessive denials are throttled. The dashboard has its own local listener. The gateway rejects manual reservations and bulk queue and match listings. Send UTF-8 JSON with Content-Length, at most 64 KiB. Chunked and encoded bodies are rejected. Use one role header per request. The release JAR requires the supervisor's ephemeral internal credential. Earlier phase launchers retain their original development behavior.

Mutation and privileged gateway calls, plus errors, produce JSON audit records on stdout with role, partition, area, method, status and duration. Collect logs on the host with restricted access and rotation. No request bodies, query strings, raw keys or player identifiers are included in these records. Access keys identify services. User-level auditing belongs in the game backend. To rotate keys, change the secret source and restart the supervisor. Rotate a database password on PostgreSQL itself before changing the application secret. Compose initialization variables do not update existing volumes.

## Phase 25 — build and check

Use Java 21+, Maven, Node 22+ and Docker Compose. Run from the source directory. Correctness tests use isolated PostgreSQL schemas and Redis keys. The smoke check creates one synthetic player. These commands assume local development database settings.

```powershell
docker compose up -d --wait
mvn -Pphase25 "-Dbackend=true" "-Dtest=RegionalApiTest,RankedApiTest,FairTeamsTest,IntegrityApiTest,IntegrityTest,EngineTest" package
node --test phase14.test.mjs phase23.test.mjs phase24.test.mjs
node phase25-smoke.mjs
node phase25-release.mjs pack target/release-25
node phase25-release.mjs verify target/release-25
```

Use a new output directory on each build. The packer includes only the runtime files, default manifest, SQL, recovery and operations tools, and documentation. Hashes detect file changes. Store the verified release and checksum manifest in a trusted artifact store. To customize placement, edit phase23.json before packaging. Rebuild after any manifest change. The worker skips regional scans when the available ticket window cannot fill a lobby and avoids projecting players for sites with no measurements. No performance improvement is claimed without measurements.

## Deploy and roll back

Copy the package to a dedicated host with the listed prerequisites. Use a stable Compose project name across releases so volumes stay attached. The same host ports cannot be shared with another running stack. Ensure the six secrets are set. The included PostgreSQL and Redis layout assumes a private host. It retains a privileged local database account, local Redis and a single primary per shard. Use managed credentials, access controls, external backup retention and a process supervisor for a production installation.

```powershell
Set-Location target/release-25
$env:COMPOSE_PROJECT_NAME = "matchmaking"
node phase25-release.mjs verify
node phase25-server.mjs plan
node phase25-release.mjs init
if ($LASTEXITCODE) { throw "Initialization failed" }
node phase25-release.mjs serve
```

Initialization starts the Compose dependencies and installs the schema. Stop prior services and take a verified backup first on upgrades. The foreground serve command verifies files and prerequisites, checks placement, starts replicas and opens gateways on ports 8091 and 8092 plus the dashboard on 8093. Register this command with the host supervisor using the release directory as its working directory. The two default partitions require twelve JVMs. Check memory and database capacity before rollout.

From a separate terminal with the same secret source, verify both listeners and the dashboard before opening traffic.

```powershell
foreach ($port in 8091,8092) {
  Invoke-RestMethod "http://127.0.0.1:$port/local/ranked/api/ranked/seasons" -Headers @{"X-Backend-Key"=$env:MM_BACKEND_KEY}
}
Invoke-RestMethod "http://127.0.0.1:8093/metrics" -Headers @{"X-Ops-Key"=$env:MM_OPS_KEY}
```

Require fresh healthy samples and review errors before enabling traffic. Stop traffic and the supervisor if startup or checks fail. For a schema-compatible release, restart the previously verified protected package with the same project name and database. Never expose an older development gateway as a rollback. For incompatible storage changes follow the [recovery procedure](PHASE23.md) before switching. Reconcile any writes since the backup.

## Optional endurance exercise

This is never run by build, packaging, init or serve. Use only a dedicated test host with a fresh deployment, its own Compose project, separate secrets and no live traffic. On that host start Compose dependencies with the phase14 profile and use the following commands from the release package.

```powershell
node phase25-server.mjs init phase25-soak.json
node phase25-server.mjs serve phase25-soak.json
```

From a second terminal with the same test credentials, explicitly opt in only when endurance testing is authorized.

```powershell
node phase25-endurance.mjs --run-isolated-soak 30
```

The driver checks for a single idle /soak/ranked partition, creates ten test players, alternates gateways and team wins, verifies site selection, roster membership and season-one game counts, and writes per-round health and elapsed times to target/endurance-*.jsonl. It stops on failed checks or stale metrics. Ctrl+C requests a stop after the current round. A failed run can leave active tickets or matches. Use a fresh isolated environment for another run. A passing run requires a final passed record and exit code zero. It does not establish peak capacity or host-level failover.
