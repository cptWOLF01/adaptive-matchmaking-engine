# Phase 13

This is a single-host deployment with separate processes. It runs on loopback.
PostgreSQL holds the authoritative player, ticket and match records. Redis
provides a queue-size hint. The benchmark data does not establish multi-host
capacity or production readiness.

## Build and verify

Use JDK 21, Maven, Node 22 or newer, PowerShell 7 and Docker Compose from this
directory. Use the project's development database on port 15432 and Redis
on 56379. If the database port differs, set `MM_DB_PORT` consistently for
Compose and all launchers.

```powershell
docker compose up -d --wait
mvn -Pphase13 "-Dbackend=true" package
node --test phase13.test.mjs
node phase13-smoke.mjs
```

The smoke check starts two temporary partitions with identical player IDs.
It queues five players per partition, terminates one test worker, checks
that the queues remain separate, and admits five more in each. It checks
replacement, authenticated completion, replay and final database counts.
It stops its processes and removes only its own schemas and Redis keys.
It does not start a benchmark.

## 13.1 Independent generators

The fixed-rate controller forks two Node processes with separate HTTP
connection pools and a common start time. Even and odd packet positions
give the processes disjoint player IDs. Each allows 128 requests in flight.
The harness counts skipped, dispatched, rejected, admitted and matched
players separately. A packet skips dispatch if it is over 100 ms late,
the issuer is saturated or the window has ended. The sum of the two
individual concurrency peaks is an upper bound. A scheduler pause above
five seconds fails the stage before publishing a completed suite.

On Windows the optional decimal `MM_ISSUER_MASK` and `MM_SERVICE_MASK`
must specify disjoint, available logical CPUs. For example on a machine
with 12 available logical CPUs, 3 selects CPUs 0 and 1 and 4092 selects
CPUs 2 through 11. The benchmark coordinator applies the service mask
before starting Java. Each issuer switches to its own mask. Leave both
unset for the normal scheduler. JVM heap limits are 384 MiB per service,
and each issuer has a 512 MiB old-space limit. These are heap limits.
Docker resource allocation and process resident memory are separate.

## 13.2 Start the services

Use a fresh local game key. Keep the key on the trusted results client.
The following example starts four matching threads per partition. The
default partition is `local/ranked`. Every additional partition starts
five more JVMs, so check memory and database connection capacity first.

```powershell
$env:MM_TELEMETRY_KEY = [Guid]::NewGuid().ToString('N')
$env:MM_WORKERS = '4'
node phase13-server.mjs local/ranked
```

The gateway listens on 127.0.0.1 ports 8091 and 8092. Either listener can
reach both admission replicas. Each prefers its own worker for status and
manual matching. A surviving replica handles new requests during replacement.
The gateway returns 503 if no owner is ready and never retries a write on its
own. An unavailable results process must recover before completion can resume.
The launcher restarts exited services with backoff and checks their role,
schema, Redis key and worker count before publishing new ports. Press Ctrl+C
in the launcher to stop it. Persistent partition data survives a restart.

| Request beneath the partition's API path | Process |
| --- | --- |
| Player creation and reads, enqueue, list and cancel | Admission |
| Worker status, manual match creation and automatic matching | Worker |
| Match history, match reads and authenticated telemetry | Results |

The key for telemetry is sent in `X-Game-Key`. The gateway does not forward
that header to the admission or worker processes. The combined server has
its own configuration. Stop it before using the same ports.

### Manual check in another PowerShell terminal

Use an empty development partition. The following creates ten real local
test profiles. The game remains active until a trusted result is submitted.
The disposable smoke check above includes the entire result flow.

```powershell
$api = 'http://127.0.0.1:8091/local/ranked/api'
Invoke-RestMethod "$api/worker"
$members = foreach ($i in 1..10) {
    $p = Invoke-RestMethod "$api/players" -Method Post
    @{ id = $p.id; ping = 30 }
}
Invoke-RestMethod "$api/queue/solos" -Method Post -ContentType application/json -Body (ConvertTo-Json -InputObject $members)
Start-Sleep -Seconds 1
Invoke-RestMethod "$api/matches"
Invoke-RestMethod "$api/queue"
```

Look for one match with two teams of five and no remaining tickets.

## 13.3 Queue and database isolation

Each configured `region/mode` gets a schema and Redis key named
`mm_<region>_<mode>`. Components start with a lowercase letter and contain
up to 16 lowercase letters or digits. Unknown routes return 404. Profiles
and ratings are local to each partition. This does not implement shared
accounts or cross-region migration.

Two admission replicas use up to eight database connections each. Each
worker process uses its thread count plus two. Results use up to ten.
The maximum per partition is therefore 30 plus the worker count. Every
pool has a one-connection idle minimum. PostgreSQL row locks and transaction
counts protect reservations. Committed Redis removals run through a bounded
executor with caller backpressure. Large removals pipeline chunks of 256
IDs. Rollback leaves queued tickets intact. A Redis outage falls back to
PostgreSQL, and reconciliation repairs stale hints.

## 13.4 Benchmark coverage

[Comparison and coverage](benchmarks/phase13-comparison.md) · [Charts](benchmarks/phase13-chart.html)

Review existing results without launching any services or traffic.

```powershell
node phase13-report.mjs --partial
node scale-chart.mjs --phase13
```

The harness supports 2, 4, 8 and 16 worker threads across two worker
processes. Tests use disposable partitions. The following commands are
optional long runs. They are independent of the functional checks above.
Choose suites explicitly. An existing result is replaced on successful
completion unless `-Resume` skips it. Only resume runs from a compatible
build and configuration.

```powershell
.\phase13-load.ps1 -Suites solo,bulk -Workers 4,8
.\phase13-load.ps1 -Suites ramp -Workers 2,4,8,16 -Resume
.\phase13-load.ps1 -Suites lifecycle -Workers 2,4,8,16
.\phase13-load.ps1 -Suites recheck -Workers 8,16
.\phase13-load.ps1 -Suites soak -Workers 4 -Seconds 1800
```

Fixed-rate suites span 500 through 50,000 offered players/s. The ramp
creates and queues 25k, 50k, 100k and 250k players using 16 clients.
The lifecycle suite sends three rounds of 100 results and retries them.
The recheck covers the first four individual request rates. The endurance
suite accepts 1,800 to 3,600 seconds per configuration. Before timing, it
restarts a test worker and disconnects only its own database and Redis
relays. The first third is paced. The remainder uses continuous 400-player
waves. This measures lifecycle stability rather than a sustained fixed rate.

Use the strict report command without `--partial` only when all suites
and rechecks have completed. The saved runs predate the final readiness
and supervision changes. Missing stages are never inferred from older
versions. Interrupted samples remain separate from the comparison.
