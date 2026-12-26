# Phase 14

Phase 14 distributes queues across independent PostgreSQL instances.
Inside each queue, PostgreSQL hashes the ticket UUID into smaller tables
called lanes. A party always has one ticket. The existing HTTP API, team
balancing, calibration and result processing rules stay the same.

## Local topology

The example [manifest](phase14.json) configures the following routes.

| Route | PostgreSQL service and port | Redis service and port | Matching threads | Lanes | Maximum pooled connections |
| --- | --- | --- | ---: | ---: | ---: |
| /local/ranked/api | db · 15432 | redis · 56379 | 4 | 4 | 34 |
| /local/casual/api | db2 · 15433 | redis2 · 56380 | 2 | 2 | 32 |

The two database instances have separate Docker volumes. The optional
second pair uses the Compose profile `phase14`. The launcher discovers
the published loopback ports from Compose. Override `MM_DB_PORT`,
`MM_DB2_PORT` or `MM_REDIS2_PORT` before starting Compose if needed.
These services still share the host's physical resources.

## Build and check

Use PowerShell 7, JDK 21, Maven, Node 22 or newer and Docker Compose.
Run from the project directory.

```powershell
docker compose --profile phase14 up -d --wait
mvn -Pphase14 "-Dbackend=true" package
node --test phase14.test.mjs
node phase14-server.mjs plan
node phase14-smoke.mjs
```

`plan` validates the manifest without connecting to the stores. The
smoke check uses unique temporary schemas, Redis keys and a disposable
directory. It checks adoption, reinitialization, lane resizing and
placement protection, then plays one ten-player game on each database.
It checks party membership, identical player IDs across isolated routes,
result replay and empty final queues. It removes the test resources.
None of these commands starts the performance harness.

## Start a persistent deployment

Stop any earlier gateway on ports 8091 and 8092. Check the plan and use
the intended manifest explicitly. The example uses local development
credentials. Supply a game key in the environment, never in the manifest.

```powershell
node phase14-server.mjs plan phase14.json
node phase14-server.mjs init phase14.json
node phase14-server.mjs status phase14.json
$env:MM_TELEMETRY_KEY = [Guid]::NewGuid().ToString('N')
node phase14-server.mjs serve phase14.json
```

Keep the key available to the trusted game server. Ctrl+C stops the
gateway and its child processes. The data persists. On subsequent starts
use `serve` with the same manifest. It verifies the directory and physical
placement without creating missing storage. The two gateway listeners
share the admission replicas and each prefers its own matching process.

In another terminal, check worker counters and the queue layout.

```powershell
Invoke-RestMethod 'http://127.0.0.1:8091/local/ranked/api/worker'
Invoke-RestMethod 'http://127.0.0.1:8092/local/casual/api/worker'
node phase14-server.mjs status phase14.json
```

The existing [manual player and match example](PHASE13.md#manual-check-in-another-powershell-terminal)
works on these paths. `status` counts party tickets per lane and reports
the oldest waiting ticket age in milliseconds. It queries the live tables,
so avoid polling it on every request. The worker endpoint reports
`laneFirstAttempts`, `globalFirstAttempts`, committed games per worker
and failed ticks. A lane attempt can fall back to the parent within the
same transaction.

## Placement and capacity

- One region and mode owns its player profiles, queue, game history and
  party history in a single schema. IDs are local to that route. Use the
  same route for admission, cancellation, result reporting and retries.
- The primary database stores the directory in
  `phase14_catalog.placements`. A placement UUID is also stored on the
  owning database. Missing data, an unexpected UUID or a silent change of
  database, Redis service or lane count blocks startup. Normal matchmaking
  transactions do not query the directory.
- Choose 2, 4, 8 or 16 workers and independently choose 2, 4, 8 or 16
  lanes. The launcher checks the sum of the maximum connection pools per
  database against its manifest budget and available PostgreSQL connection
  limit. Each queue uses two admission pools of eight, one results pool of
  ten, and two worker pools of half the thread count plus two each. Leave
  capacity for other applications and administration. Each queue starts
  five JVMs.
- To add a region or mode, add a unique queue entry, then plan, initialize
  and restart. To add another physical pair, define the loopback Compose
  services with compatible credentials and add them to `shards`. Changing
  thread counts only requires a restart. Keep all deployed databases in
  the manifest for duplicate placement checks.
- Redis is a per-queue hint. The primary key, lock order, assignment
  guards and match writes remain transactional on one PostgreSQL shard.
  Workers skip locked rows. Every fourth attempt checks the parent queue.
  If a lane has fewer than ten players, the worker immediately retries
  against the parent. A surviving worker can visit every lane.

## Adopting existing Phase 13 data

Back up the database and stop all writers for the affected queues. Keep
each existing queue on its current database and Redis service. If both
queues are already on `db`, edit the example manifest first. The extra
database can be used for new queues. Review all routes before explicitly
adopting existing schemas.

```powershell
node phase14-server.mjs init phase14.json --adopt
node phase14-server.mjs status phase14.json
```

Adoption requires an exclusive lock and copies the existing ticket rows
into the partitioned table. It checks ticket counts and references against
the players table before committing. The previous table is preserved as
`queue_before_phase14` for inspection. It becomes stale after the first
new write. Use a consistent backup for rollback. Initialization is
transactional per queue. If interrupted, repeat the same initialization
to finish reserved placements before serving.

## Resize a busy queue offline

Back up the data, stop the affected services and change only the target
queue's `lanes` in the manifest. For example, after changing ranked from
four to eight lanes, run the following commands.

```powershell
node phase14-server.mjs plan phase14.json
node phase14-server.mjs resize phase14.json local/ranked
node phase14-server.mjs status phase14.json
```

The directory records a pending resize. PostgreSQL detaches the old lane
tables, copies tickets into the new layout, verifies row counts and
removes the detached tables in one transaction. Allow disk space for both
copies. The operation leaves ticket IDs and player assignments unchanged.
If interrupted, retry the same command with the same requested lane count.
Serving is blocked until the layout and directory agree.

This is explicit placement with offline lane redistribution. Moving a
whole queue between databases, cross-region account synchronization,
database replication and automatic primary failover are outside this
deployment. Back up the directory and every database together.
