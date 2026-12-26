# Competitive matchmaking server

**Frozen for staging.** Local legacy schema migration passed. See the [freeze record](FREEZE.md) for verification and remaining gates. No deployment.

**Phase 25 deployment candidate for private staging.** The packaged server retains its existing rating policy. The final experimental estimator improved all three averages against that server in mixed simulations, but increased rating bias for recurring partners. Algorithm tuning is frozen pending real match evidence.

## Final bounded bottleneck check

The optimized build skips redundant party-size counting for solo splits whose population was already validated. Party splits still check every member count. No change to rating policy, scoring or tie order. Three paired runs reduced median 500-player engine time from **1.545 to 1.389 ms (10.1%)**. The median of run p95 values was 3.711 versus 2.612 ms. All 150 replay cases matched. See the [report](REPORT.md) and [raw timings](checks/profile-paired.csv). The earlier 2.955 ms figure below is historical.

Before staging, verify the target queue schema includes solo_id and the other snapshot columns. The local legacy public table now includes solo_id. Do not point current workers at an unmigrated queue.

## Final calculation status

Six paired mixed simulation seeds. The change column subtracts the packaged server result from the experimental result before rounding. pp means percentage points.

| Measure | Server | Final experiment | Change | Goal | Status |
|---|---:|---:|---:|---:|---|
| Matches with hidden win probability from 45% to 55% | 49.84% | 54.22% | +4.38 pp | >=80% | Open |
| Mean absolute probability error | 6.159 pp | 5.687 pp | -0.472 pp | <3 pp | Open |
| End-of-season mean absolute rating error | 46.14 | 40.99 | -5.15 | <30 | Open |
| Median time for 500 solo players | 2.955 ms | Unmeasured | — | <5 ms | Server passed |

Read the [final report](REPORT.md) for formulas, limitations, raw data and the release decision. The [operator guide](PHASE25.md) covers credentials, topology, installation and rollback. [Release notes](RELEASE.md) include earlier tuning measurements on different seeds.

## Deployment path

Extract the verified runtime ZIP into a new private directory. Use Java 21, Node 22+ and Docker Compose. Verify the external SHA-256 before executing any bundled code. Run these read-only checks from the extracted directory.

~~~powershell
node phase25-release.mjs verify
node phase25-server.mjs plan
~~~

Provision the six independent secrets and stable COMPOSE_PROJECT_NAME described in the operator guide. Use a separate staging database. Only initialize a fresh installation. Require a reviewed backup and migration plan for upgrades. Follow the readiness and rollback gates in the report before enabling traffic.

## Source project and historical phase instructions


A game-agnostic adaptive competitive matchmaking engine. No game client.

[Phases 24–25 — service security, release packaging and deployment](PHASE25.md) covers the protected gateway, operator checks, optional endurance exercise and rollback.

[Phases 21–23 — regional game sites, live operations and recovery](PHASE23.md) includes the dashboard, replicated application services and PostgreSQL recovery drill.

[Phases 18–20 — rollout controls, ranked seasons and party fairness](PHASE20.md) ship together in the Phase 20 server. The new team optimizer starts in shadow mode.

[Phase 17 — independent review](PHASE17.md) prepares blind review packets, resolves disagreements and exports validated Phase 16 datasets.

[Phase 16 — offline integrity validation](PHASE16.md) replays labeled matches and compares detector errors and review thresholds on held-out players.

[Phase 15 — competitive integrity](PHASE15.md) adds optional match analysis, private case review and decision history to single-server and sharded deployments.

## Phase 14 — database scaling and queue sharding

[Deployment, migration and manual checks](PHASE14.md) · [Shard manifest](phase14.json)

Each region and mode has an explicit PostgreSQL and Redis assignment.
PostgreSQL distributes whole party tickets across indexed hash partitions.
Workers rotate across these partitions and also scan the parent queue
to find compatible players across partitions. The deployment tool checks
connection budgets and database identity before serving traffic.
The Phase 14 checks are functional tests only. No new throughput numbers
are claimed.

## Phase 13 — distributed services

[Setup and manual checks](PHASE13.md) · [Measurements and coverage](benchmarks/phase13-comparison.md) · [Interactive charts](benchmarks/phase13-chart.html)

The split deployment uses a local gateway, independent admission, matchmaking
and results processes, and a PostgreSQL schema and Redis queue per region and
mode. Two independent load generators can exercise it. The original combined
server remains available. The service checks use two ten-player queues. The
long performance runs are opt-in and their coverage is recorded separately.

## Solo admission tuning

[Before and after](benchmarks/tuned-comparison.md) · [Interactive charts](benchmarks/tuned-chart.html)

Individual requests share a bounded admission queue. With at least 16
outstanding solo submissions on one API, a writer allows up to 3 ms for
small batches to fill. Backlogs bypass this delay. With lighter traffic a
second arrival can wake the writer immediately. Each player's result is
acknowledged after commit. The PostgreSQL admission query locks existing
players in ID order and reuses their tuple locations only within that same
statement. No physical row identifiers are stored on tickets.

To rerun the comparison from PowerShell, keep the original `scale-*`
baseline files in `benchmarks`. The following commands write `tuned-*`
results. The optional first-pass and standalone comparison rows use saved
diagnostic artifacts from the original tuning session.

```powershell
docker compose up -d --wait
mvn -Pscale "-Dbackend=true" package
.\tuned-sim.ps1
.\tuned-load.ps1
.\tuned-load.ps1 -Suite soak
node queue-profile.mjs --tuned
node admission-profile.mjs
node tuned-report.mjs
node scale-chart.mjs --tuned
```

Use `.\tuned-load.ps1 -Suite solo -Workers 4` for one fixed-rate suite.
For the shared-host endurance comparison, launch the soak command in two
terminals with `-Workers 4` and `-Workers 8` about 70 seconds apart. With
no worker option the script runs the two tests sequentially.

## PostgreSQL and worker scaling

[Interactive charts](benchmarks/scale-chart.html) · [Benchmark comparison](benchmarks/scale-comparison.md) · [Queue profile](benchmarks/queue-profile.json)

Each API runs one worker by default. Use `--mm.worker.parallelism=2` on
each of two instances for four workers, or `=4` for eight. Both instances
must share a database schema and Redis queue key. Check `GET /worker` on
each instance for per-thread match counts and failed ticks. Each scheduled
worker claims whole tickets with PostgreSQL row locks and skips locked rows.
Solo admission stores the player's matching inputs on the ticket in the same
transaction. Ratings must remain unchanged while queued. Parties and tickets
created before the migration use the player lookup. Automatic reservations
use a transaction-local 10-second statement timeout. Planner settings favor
indexed lookups for short admission and assignment lists. Bulk solo requests
wait outside the connection pool for one of four permits per instance. A
five-second wait returns HTTP 503. The default pool has ten connections,
so account for other traffic before increasing worker parallelism.

Run from the project directory in PowerShell with Docker, JDK 21, Maven and Node.
The load harness creates disposable schemas and Redis keys. Use a local
development database with enough disk space for the generated WAL.

```powershell
docker compose up -d
mvn -Pscale "-Dbackend=true" package
node queue-profile.mjs
.\scale-load.ps1
.\scale-sim.ps1
.\scale-load.ps1 -Suite soak
node scale-report.mjs
node scale-chart.mjs
```

Use `-Suite bulk -Workers 4` for a shorter run. Other suites are `solo`,
`ramp`, `lifecycle` and `soak`. The soak command runs 30 minutes per
configuration sequentially by default. To share the host during endurance,
run the soak command in two terminals with `-Workers 4` and `-Workers 8`.
The report uses the saved Phase 12 baseline. Preserve the original CSV and
JSON files when repeating the comparison.

## Phases 11 and 12 — calibration and recovery

[Interactive dashboard](benchmarks/phase12-dashboard.html) · [Rating comparison](benchmarks/phase12-comparison.md) · [Distributed load comparison](benchmarks/phase12-load-comparison.md) · [Recovery and endurance evidence](benchmarks/phase12-recovery.json)

Phase 10 remains available as the comparison policy. The newer update is
opt-in. Set `MM_TELEMETRY_KEY` privately and use `MM_TELEMETRY_CALIBRATED=true`
on every instance, or pass the corresponding flag shown below. The API uses
the same authenticated game-result contract as Phase 9. Never give clients
the server key. Do not mix rating policies on the same active queue.

```powershell
docker compose up -d --wait
mvn -Pphase12 "-Dbackend=true" package
java -jar target/engine-phase12.jar --server.port=8092 --mm.telemetry.calibrated=true
```

Use the manual result example in Phase 9 with the same key in both shells.
The API falls back to ADAPTIVE when the key is absent. With a key,
`mm.telemetry.calibrated` takes precedence over `mm.telemetry.robust`.
The reliability state is shared in PostgreSQL. A policy change reuses the
existing rating, uncertainty, evidence, risk and party history.

### Results and rollout

The 500-player, 100-day season averaged 71.96% truly close games on clean
reports, up from 69.83%. Mixed faults produced 60.50% versus 60.58%.
The mixed-fault carried-player bias fell from +52.85 to +32.90, but
the false-flag count rose from 0.27 to 0.44 per 500-player validation
seed. Keep evaluating the policy before enabling it by default.

The fastest measured 20-second stage was 14,807.5 matched players/s at a
15,000/s batched target. Queue p95 then rose from 413 ms to 8.949 s at
20,000/s and 28.506 s at 25,000/s. Investigation should start with the
worker's PostgreSQL reads at large queue depths. These single runs do not
establish sustained capacity. The report shows skipped sends separately.

### Rating changes

Phase 11 gives an uncertain player more room to correct an initial estimate
and retains uncertainty when a strong performance conflicts with the prior.
Only one quarter of the earlier role discount remains. The first perfect
report has limited influence and subsequent consecutive perfect reports use
the team result until a non-perfect report arrives. With established players
in repeatedly mismatched groups, the model discounts both gains and losses.
These are experimental parameters evaluated with synthetic data.

The [first calibration run](benchmarks/phase12-first-comparison.md) showed
increased inflation under unreliable reporting. After reviewing it we changed
perfect-report handling, the repeated-party discount and the shared correction.
We reran the same seeds, so those comparisons are exploratory. No new
independent holdout or real gameplay feed was used. The ramp and fixed-rate
runs only create matches. The endurance workload uses solo players with
ordinary balanced reports. The authenticated result replay also exercises
perfect reports and repeated rosters.

### Failure behavior

PostgreSQL owns the queue. A Redis error opens a five-second cooldown and
the worker takes its batch limit from configuration. Every ten seconds each
worker can restore up to 512 live tickets and inspect up to 512 Redis
entries older than a minute for cleanup. Row locks and SKIP LOCKED keep
workers from assigning the same party. New admissions remain unacknowledged
until commit. On shutdown the server stops taking work and gives the solo
writers up to ten seconds to drain. Individual requests can share a
transaction containing up to 128 separate tickets.

Database failures can interrupt an HTTP request. There is no second writable
database. Workers retry on later ticks after connectivity returns. For an
ambiguous admission response, inspect the player's ticket and active game
before submitting again. A committed result can be safely replayed with
the same match ID and winner. The recovery exercise tests lost connections
to the primary, not database host failover or backup restoration.

### Reproduce the measurements

Use Windows PowerShell, Java 21, Maven, Node 22+ and Docker Compose. Build
the Phase 12 jar as above. Start the Compose services and run these scripts
from the project directory. Each distributed run starts two local Java
processes on random ports with an isolated PostgreSQL schema and Redis key.

```powershell
.\phase12-load.ps1
.\phase12-sim.ps1
.\phase12-recovery.ps1
node phase12-report.mjs
node phase12-dashboard.mjs
```

The ramp uses 25k, 50k and 100k players. Each fixed stage lasts 20 seconds
after a five-second warmup per suite. Targets are 500, 1k, 2k, 5k, 10k,
15k, 20k and 25k players/s. The gateway uses at most 50 players per request.
The generator has a 256-request concurrency ceiling and drops sends more
than 100 ms late. Compare dropped, admitted, matched at deadline and drained
counts separately. No historical 15k, 20k or 25k run exists.

The recovery test cuts only local test relay connections. It stops one
child worker after nine acknowledged admissions, starts a replacement,
replays a result, tests Redis loss and stale entries, interrupts database
connections and verifies a retry after reconnect. The 600-second default
endurance test repeatedly queues 100 players, finishes ten games per wave
and checks each player's final update count. It limits waves to one per
second and waits for the previous wave to finish. It is a correctness
test under sustained play, not a peak completed-game throughput test.

## Phase 10 — report reliability and high-rate testing

[Simulation and role comparison](benchmarks/phase10-comparison.md) · [Distributed throughput and resources](benchmarks/phase10-load-comparison.md)

Use the Phase 9 authenticated result contract below. Set the same private
`MM_TELEMETRY_KEY` and `MM_TELEMETRY_ROBUST=true` on every API instance.
Without a key the app uses winner-only ADAPTIVE ratings. With the key alone
it uses Phase 9. Phase 10 changes the result update. The competitive worker
still reads the resulting rating on the next queue entry. Run a single
policy across the cluster and finish active games before switching.

Build and run locally with Java 21, Maven, PowerShell, Node 22+ and Docker
Compose. Run the timed tests on their own before starting the CPU-heavy
simulation. The load harness launches two local APIs with a temporary key
per run and drops only its randomly named test schema and Redis queue.

```powershell
docker compose up -d --wait
mvn -Pphase10 "-Dbackend=true" package
.\phase10-load.ps1
.\phase10-sim.ps1
node phase10-report.mjs
```

For a manual game use the Phase 9 client example below after setting the key
privately in both shells and starting this build with the additional flag.

```powershell
java -jar target/engine-phase10.jar --server.port=8092 --mm.telemetry.robust=true
```

### How reports affect ratings

The server selects the role's statistic and estimates the expected success
rate against the opposing roster. It assumes a 4.5% symmetric event error
rate. Each duelist, support and objective opportunity contributes 1, 0.8 and
0.65 effective observations respectively, capped at 16. These are explicit
starting assumptions for correlated events. Real gameplay samples are
needed to estimate role weights and event error rates.

PostgreSQL stores `report_risk` alongside `perfect_streak`. Reports of at
least 90% success receive less weight when they exceed expectations,
especially after losses. Ordinary reports reduce risk gradually. Missing
reports leave history intact. At risk 0.8 or higher, or on a loss after
three consecutive perfect reports, the player gets the team-only update.
This is an uncertainty measure and cannot establish misconduct.
With at least two usable reports, a shared correction removes 85% of the
mean extra rating change, capped at eight points per observed participant.
Team-only participants do not share the correction. Retries cannot apply
the correction twice. No raw player history is exposed on the public API.

### Reading the comparisons

The simulation replays every Phase 9 row, then runs the same five feed
conditions with Phase 10. The report verifies historical equality, paired
seeds and arrival counts. Validation also measures error for each role and
the synthetic inflated-report cohort. Cohort labels are used only during
evaluation. All roles use the same synthetic contest model.

The distributed ramp uses 25,000, 50,000 and 100,000 players. Both fixed
tests use 20-second stages at 500, 1,000, 2,000, 5,000 and 10,000 scheduled
players per second. Batches contain 10, 20, 40, 50 and 50 players. Above the
historical range there is no Phase 9 baseline. A target is offered traffic,
not a capacity guarantee. Separate client drops, late completions and the
sub-ten-player tail when judging throughput. The three-round lifecycle test
checks 300 results, opposite-server retries, shared risk and party history.
It does not establish completed-game capacity at the admission targets.

## Phase 9 — server telemetry and distributed roster history

[Paired simulation results](benchmarks/phase9-comparison.md) · [Monitored load comparison](benchmarks/phase9-load-comparison.md)

Phase 9 is opt-in. Set the same private `MM_TELEMETRY_KEY` on every instance
before startup to enable the competitive matcher and authenticated result route.
Unset it to keep the original ADAPTIVE workers and winner-only route. Use an
empty queue and finish active games before switching all instances together.
The Spring schema initializer adds a shared PostgreSQL roster table and a
JSONB telemetry column. Redis remains the queue index. The matcher loads
party history in one query per worker batch and writes raw player priors into
the snapshot. The probability includes projected ping and party adjustments.
Result processing locks the game, saves the reported statistics, updates ratings
and roster history, and releases players in the same transaction.

### Manual result test

Run the Compose services and build with `mvn -Pphase9 package` using JDK 21.
Set the environment variable privately in the server and test client shells.
Start the new local API on a free port with the default worker enabled.

```powershell
java -jar target/engine-phase9.jar --server.port=8092
```

Use a dedicated test database and Redis queue. Stop other workers attached to
that queue first. From another PowerShell window, submit two parties and a
partial game report. The worker will include all ten members in the result.

```powershell
$base = "http://127.0.0.1:8092/api"
$players = 1..10 | ForEach-Object { Invoke-RestMethod -Method Post -Uri "$base/players" }
foreach ($start in 0,5) {
    $members = $players[$start..($start+4)] | ForEach-Object { @{id=$_.id;ping=30} }
    Invoke-RestMethod -Method Post -Uri "$base/queue" -ContentType application/json -Body (ConvertTo-Json -InputObject $members)
}
$id = $players[0].id
for ($i=0; $i -lt 60; $i++) {
    $game = (Invoke-RestMethod "$base/players/$id").activeGame
    if ($game) {break}
    Start-Sleep -Milliseconds 250
}
if (!$game) {throw "Worker did not create a match"}
$body = @{}
$body["$id"] = @{role="SUPPORT";assists=@{wins=8;attempts=12}}
$headers = @{"X-Game-Key"=$env:MM_TELEMETRY_KEY}
Invoke-RestMethod -Method Put -Uri "$base/matches/$game/telemetry?winner=A" -Headers $headers -ContentType application/json -Body ($body | ConvertTo-Json -Depth 5)
Invoke-RestMethod "$base/players/$id"
```

The player should have one rated game and no active game. Replaying the same
winner does not apply a second update. A different winner returns 409. A bad
key or the winner-only route returns 403 in this mode. The first successful
submission is final. Send an empty JSON object for a game without statistics.

| Server-assigned role | Contested events supplied by the game server |
|---|---|
| DUELIST | `duels` |
| SUPPORT | `assists` |
| OBJECTIVE | `objectives` |

Each field contains wins and attempts for comparable opportunities against
opponents. Only the role's field counts. Missing data or counts outside 4–100
valid attempts fall back to the team update. Perfect or zero scores are
discounted to 5/6 or 1/6. After three consecutive valid perfect reports,
only the team update applies until a valid non-perfect report arrives.
Missing data leaves that player's streak intact. The estimator limits effective samples to 16.
The shared key authenticates the submitting server. It cannot establish the
truth of plausible false reports. Keep the API on a trusted network, protect
the key in transit and apply a retention policy to raw statistics before any
external deployment. The simulator models contested events for all roles with
the same probability distribution. No external game feed is connected.

### Reproduce Phase 9

From this directory in PowerShell with Java 21, Node 22+, Maven and Docker Compose
run the following commands.

```powershell
docker compose up -d --wait
mvn -Pphase9 "-Dbackend=true" package
.\phase9-load.ps1
.\phase9-sim.ps1
node phase9-report.mjs
```

Run the suites sequentially to avoid competing for CPU during timed stages.
Load tests use isolated schemas, random keys and two local API processes.
The ramp and fixed-rate tests end at match reservation. A separate lifecycle
run measures result processing, cross-instance retries and repeated rosters.
The season simulation retains its own inactivity model. Worker load tests
use newly created accounts and do not validate returning-player behavior.

## Competitive season simulation

[Interactive season results](benchmarks/season.html) · [Summary CSV](benchmarks/season-summary.csv) · [Per-seed CSV](benchmarks/season.csv)

Run from this folder with JDK 21 and Node.js. The simulation uses the Java
matching engine directly and requires no databases or running API.

```powershell
javac -d target/replay src/main/java/mm/*.java
java -Xmx512m -cp target/replay mm.Season 30000 20 | Set-Content -Encoding ascii benchmarks/season.csv
node season-report.mjs
```

The arguments select the first seed and seed count. This run uses seeds
30000–30019, 100 and 500 registered players, and 100 simulated days.
Six policies share the arrival schedule, evolving hidden skills, party
membership, ping samples and random outcome draws by day and region.
The simulator gives only ratings, ping and observable history to the matcher.
This is a synthetic stress scenario. No production player data was used.

- Each player gets at most one game per day. Activity varies between 65%
  and 95% by day of week. Starting skill is a mixture centered at 1200,
  1500 and 1900. Hidden skill changes daily. About a fifth of players start
  with a provisional rating. Recurring duos and trios sometimes play solo.
- Route each ticket to the region with the smallest worst-member ping out of
  three regions. Reject tickets above 100 ms everywhere. Join times span
  seconds 0–5. Unmatched tickets expire after second 15. No cross-region
  fallback is attempted. The simulator checks team sizes, party integrity,
  ping, join time, duplicate assignments and player accounting.
- Hidden team skill includes a recurring party bonus of 10–80 per extra
  member and a 0.6-point penalty per millisecond above 40. The baseline
  uses its ordinary fixed bonus. PARTY learns an additional adjustment per
  exact roster from win residuals, decaying by 3% per appearance and bounded
  between −60 and +90. It never writes this adjustment to individual ratings.
- One player per 20 misses days 31–50 and loses 100 hidden skill points.
  RETURN adds uncertainty and decays accumulated evidence on the first
  match after at least 14 days away. EXPERIMENT combines PARTY and RETURN.
  FIFO, ELO and ADAPTIVE use their existing rating and matching policies.
- For every 100 profiles, one expert with skill 2150 and rating 1350 queues
  with a 1250 player through day 60. They then play separately. This models
  the impact of coordinated carrying, without inferring intent from results.
- Checkpoints at days 20, 60 and 100 are cumulative. Do not add their game
  totals. Drift measures mean rating change minus mean hidden skill change.
  Late movement is the mean absolute update after day 80. Return error
  measures absolute error immediately after the first game back. Percentiles
  cover matched players only. The summary averages seeds, except coverage
  and exclusion rates which use pooled player counts.

### Day 100 results

The 20 seeds produced 469,207 matches across all policies and both populations.
For 500 players, adaptive matching placed 38.89% of games inside the true
45–55% range, compared with 28.74% for Elo and 17.93% for FIFO. Adaptive
coverage was 91.47%. Ping excluded 4.79% and 3.74% expired. Average p95
wait was 1.9 seconds. The balance estimate based on ratings was 93.05%.

The combined experiment reduced average recipient bias from +112.49 to
+92.17 points, but true balance fell to 38.62% and return error increased
from 131.54 to 136.12. Both experimental rules remain confined to the simulator.
These results measure match quality and queue behavior under the stated
assumptions. They do not measure backend throughput.

## Run the local backend

PostgreSQL uses loopback port 15432 because Windows reserved the old 55432
port on this machine. To change it, set `$env:MM_DB_PORT` in each shell
before starting Compose, the API, tests or the Node load runner.

Use PowerShell with JDK 21 and Docker Desktop running. From this folder run

```powershell
docker compose up -d --wait
$maven = (Get-Command mvn.cmd -ErrorAction SilentlyContinue).Source
if (!$maven) { $maven = (Get-ChildItem ~/.m2/wrapper/dists -Recurse -Filter mvn.cmd | Select-Object -First 1).FullName }
& $maven "-Dbackend=true" package
java -jar target/engine-0.1-SNAPSHOT.jar
```

Open [Swagger UI](http://127.0.0.1:8091/swagger-ui/index.html) or use
[OpenAPI JSON](http://127.0.0.1:8091/v3/api-docs). With an empty queue and
no competing clients, run `./demo.ps1` from another terminal in this folder.
Each run creates ten persistent players, records a Team A win and prints the ratings.
Stop a foreground server with Ctrl+C. Use `docker compose down` to stop dependencies.
The PostgreSQL volume survives this command.

| Request | Behavior |
|---|---|
| POST /api/players | Create a player with mean 1500 and uncertainty 260 |
| GET /api/players/{id} | Read current rating, ticket and active match |
| POST /api/queue | Join as a party with a JSON array such as `[{"id":1,"ping":40}]` |
| POST /api/queue/solos | Submit 1–64 distinct solo players in the same array format. Returns separate tickets in request order. Invalid or occupied players cause the whole request to roll back |
| GET /api/queue | List queued parties in arrival order |
| GET /api/worker | Read worker settings, last attempt, ticks, matches created and failed ticks |
| DELETE /api/queue/{ticket} | Cancel a whole party using its ticket UUID |
| PUT /api/matches/{id} | Supply a fresh UUID to request one 5v5 match. Retry the same UUID safely |
| GET /api/matches/{id} | Read the original teams, probability and outcome |
| GET /api/matches | List the 50 most recent matches |
| PUT /api/matches/{id}/result?winner=A | Record A or B once and release all players |

### Automatic matchmaking

One scheduled worker runs in each backend instance. Submit players to the queue,
then poll the player's profile for a non-null `activeGame` and fetch that match.
The demo waits up to 30 seconds for this assignment. Clients still submit results.
The manual match endpoint remains available and shares the same reservation logic.
HTTP 409 indicates no compatible match yet,
an occupied player or conflicting result. Submit 1–5 distinct players with
ping 0–100 ms. A completed match retains its original rating snapshot.

| Spring property | Default | Purpose |
|---|---|---|
| `mm.worker.enabled` | true | Set false for manual matching only |
| `mm.worker.delay-ms` | 100 | Delay after a tick finishes |
| `mm.worker.batch-size` | 100 | Maximum matches per transaction |

For example, append `--mm.worker.delay-ms=500` to the Java launch command.
For a second local worker, start the first instance, wait for startup, then
run `java -jar target/engine-0.1-SNAPSHOT.jar --server.port=8092` in a second
terminal. Both use the same database and Redis key. Worker counters are
per process and reset on restart. Stop older builds before upgrading. The
first startup creates `queue_tickets` from any existing queued parties.

Each join updates available players in ascending ID order and inserts one
durable ticket per party in the same transaction. Each worker claims a
temporary pool with `FOR UPDATE SKIP LOCKED`. Other workers can claim
different parties immediately. Parties return to the shared queue when their
transaction ends without a match. The worker rotates unmatched tickets in
full pools to give later tickets a chance. Original join times still determine
skill windows. Small queues do not need permanent partitions.

Redis sorted-set depth guides the worker's target, typically 10–100 matches
with up to ten tickets per target match. Busy ticks run up to four transactions,
releasing all locks between them. PostgreSQL locks protect reservations.
Each batch inserts matches, assigns players and removes the selected durable
tickets in one SQL statement. A row-count mismatch rolls back the batch. Redis
removal follows commit. A stale Redis count after a crash can affect batch
sizing but cannot assign a player. A cold cache still triggers a database
probe. Redis must be reachable for enrollment and automatic matching.

Cancellation competes only for the named ticket. Results lock one game.
Manual creation serializes retries by request UUID and may lock the entire
queue for a single match. Use the automatic workers for sustained loads.

This is an unauthenticated local development service. Keep it on loopback.
The Compose credentials are for local use only. PostgreSQL stores ratings,
queue membership, assignments and history. This version has no automatic
timeout for abandoned matches.

The backend integration test needs the Compose services and the
`-Dbackend=true` flag. It uses a temporary PostgreSQL schema and Redis key.
The core and console tests run without Docker.

## Fixed-rate stress tests

[Open the fixed-rate report](benchmarks/fixed-rate.html) to compare the runs.
The table shows players matched per second inside each 20-second window.

| Scheduled players/s | Original individual | Final individual | Tuned gateway |
|---:|---:|---:|---:|
| 500 | 146 | 187.5 | 496 |
| 1,000 | 164.5 | 344 | 982 |
| 2,000 | 189 | 590 | 1,966 |

These are achieved rates on a shared host. At 2,000/s the individual driver
skipped 28,066 scheduled slots and the gateway skipped 360. Individual mode
also saw 12 refused connections in the final 500/s stage. The gateway run
preceded the final HTTP connection changes. At 2,000/s its p95 time from
scheduled arrival to match insert fell from 12,749 to 638 ms after worker
tuning. These short runs do not establish sustained capacity.

With the Compose dependencies running and the jar built, run each command
separately from this folder. Each run launches two JVMs against a temporary
database schema and Redis key.

```powershell
node load-test.mjs --distributed --monitor --fixed 500 1000 2000
node load-test.mjs --distributed --monitor --fixed --bulk 500 1000 2000
node summarize-load.mjs target/load_<id>.json
node fixed-report.mjs benchmarks/fixed-baseline.json benchmarks/fixed-solo.json benchmarks/fixed-solo-tuned.json benchmarks/fixed-solo-final.json benchmarks/fixed-bulk-first.json benchmarks/fixed-bulk-final.json
```

Replace `target/load_<id>.json` with the path printed by the runner.
The last command regenerates the archived comparison. Pass the new
`-summary.json` file as an extra argument to include another run. The
fixed-rate runner preloads profiles using SQL. After a five-second 200/s
warm-up it schedules each rate for 20 seconds, independently of replies.
Each solo has a distinct ID and a valid ping. The ordinary mode sends
one request per player. The gateway mode sends 50 requests/s containing
10, 20 or 40 independent solos. It requires a rate divisible by 50.

The generator counts slots more than 100 ms late or over 256 in-flight
requests as dropped. Check `dispatched`, `dropped`, `accepted` and `errors`
before interpreting latency. `matchedPerSec` counts players whose match was
inserted by the deadline, excluding later drain work. `scheduledToInsertMs`
includes client delay and admission. It covers matched players only.
`peakQueue` reconstructs the peak from matched ticket and match timestamps.
The workstation and Docker VM clocks must be synchronized. The runner audits
all rosters and cancels any incomplete group of fewer than ten remaining
players between stages. The runner, servers and database share one host.

On the server, ordinary solo requests are grouped by two admission threads
per process, with up to 64 independent joins per transaction and a 512-entry
waiting queue. Each writer waits 2 ms when it receives a lone request.
Full queues return HTTP 503. Multi-player parties retain their own transaction.
Only the gateway endpoint deliberately applies an all-or-nothing contract
across unrelated players. Acknowledgments follow database commit.

## Load test the automatic worker

Use Node.js 22+, the packaged jar and the running Compose dependencies.
Run from this folder. The development server can stay up.

```powershell
node load-test.mjs 100 1000 10000
```

The runner starts another backend on an ephemeral loopback port with a 512 MiB
Java heap limit. Each run creates its own PostgreSQL schema and Redis key,
then removes them on normal completion or a handled test failure. Logs and
per-stage JSON reports stay in `target/load_*`. The run shares Docker and host
resources with the development server.

Each stage creates fresh players over HTTP, then submits solo tickets using
16 concurrent clients. All players start at the default rating. The worker
forms matches automatically. The runner checks stored rosters for duplicate IDs,
team sizes and total coverage. It leaves results unsubmitted. This workload
measures admission and assignment only. Player count is distinct from request
concurrency. The first stage includes cold-start effects.

- Join latency covers the HTTP request. Current reports measure time from
  the server's ticket timestamp to the match insert using PostgreSQL
  `clock_timestamp()`. This excludes commit and delivery to the client.
  Historical reports used transaction start, which can predate a concurrent
  join when the worker waits for a lock. The new endpoint is later in the
  transaction, so the wait figures are approximate comparisons.
- Throughput covers first join through observed completion, excluding player
  creation. Worker status is polled every 250 ms during drain.
- The runner stops on validation failure or after a 120-second drain timeout.
  A p95 wait over 10 seconds stops progression to larger stages. This is a
  local test guardrail. Inspect the JSON for which stages actually ran.

### Monitor the larger stages on Windows

Use PowerShell, Node 22+, Docker Compose and the packaged backend as above.

```powershell
node load-test.mjs --monitor --distributed 25000 50000 100000
# Use the JSON path printed at startup after the run completes.
$run = (Get-ChildItem target/load_*.json | Where-Object Name -Match '^load_[a-f0-9]{32}\.json$' | Sort-Object LastWriteTime -Descending | Select-Object -First 1).FullName
node summarize-load.mjs $run
node load-report.mjs ($run -replace '\.json$', '-summary.json') benchmarks/monitored-ramp.json
```

The `--distributed` option launches two independent JVMs on this host with
512 MiB of maximum heap each. Requests alternate between the two instances.
The runner sums both workers' counters, CPU time and working sets. Per-stage
`matchesByWorker` values show how many matches each committed. The audit
also requires both PostgreSQL and Redis ticket counts to reach zero.
Omit the option for a single process.

The runner writes newline-delimited samples alongside the JSON results.
The summary script separates profile creation from joining and draining the
queue. The report script produces a standalone HTML file beside the samples.
Each stage runs on the same isolated backend and keeps profiles and matches
from the preceding stages until cleanup. The runner removes the test schema
and Redis key on exit.

Host, Java and PostgreSQL samples are collected approximately every three
seconds, plus phase boundaries for host and database. Docker stats stream
independently. Host CPU is a percentage across all processors. Java and
container CPU use 100% per logical processor. Java memory is the process
working set, including non-heap memory. Host and Docker readings include
other activity. Sampled peaks can miss short spikes.

The PostgreSQL monitor filters active and lock-waiting sessions by application
name and table/index block counters by test schema. Commit rates, rollbacks
and deadlocks include all clients of the shared database. Database statistics
can lag and cache reads may be served by the operating system.

### Distributed results

[Two-process comparison](benchmarks/distributed-ramp.html) · [JSON](benchmarks/distributed-ramp.json)

| Players | Matches by worker | Previous → new p95 | Previous → new players/s | Peak sampled blocked sessions |
|---:|---:|---:|---:|---:|
| 25,000 | 1,243 + 1,257 | 3,025 → 355 ms | 517 → 229 | 9 → 0 |
| 50,000 | 2,516 + 2,484 | 1,546 → 271 ms | 344 → 317 | 9 → 0 |
| 100,000 | 5,022 + 4,978 | 17,764 → 269 ms | 407 → 328 | 9 → 0 |

All 17,500 matches passed the roster audit. All three stages finished with
zero failed requests, worker failures and pending tickets. The 100,000-player
stage had zero lock waits in 103 PostgreSQL samples and a combined peak Java
working set of 648 MiB. The previous run used one JVM and peaked at 442 MiB.
The 16 clients wait for responses between requests, so the slower observed
admission rate also reduced queue pressure. A fixed arrival rate experiment
would help distinguish service capacity from changes in the offered load.

### Earlier single-worker results

See the [monitored ramp](benchmarks/monitored-ramp.html) and
[JSON results](benchmarks/monitored-ramp.json). The 100000-player stage
formed all 10000 matches, but its 17.76 s p95 exceeded the 10 s guardrail.
Docker container readings started partway through the first 25000-player
stage. A separate [25000-player repeat](benchmarks/monitored-25k-repeat.html)
captured the full run and had a 10.77 s p95 versus 3.03 s in the ramp.
Arrival rates varied across runs. These are stage totals with 16 concurrent
HTTP clients, not simultaneous connections.

### Concurrent joins and batched writes

| Players | Run | Matches by end of joins / total | p95 join | p95 wait to insert | Players/s | Drain |
|---:|---:|---:|---:|---:|---:|---:|
| 100 | 1 | 8 / 10 | 692 ms | 0.91 s | 63.92 | 0.53 s |
| 100 | 2 | 7 / 10 | 1744 ms | 2.02 s | 31.05 | 0.27 s |
| 1000 | 1 | 71 / 100 | 57 ms | 0.42 s | 480.07 | 0.25 s |
| 1000 | 2 | 98 / 100 | 201 ms | 0.67 s | 146.95 | 0.27 s |
| 10000 | 1 | 982 / 1000 | 122 ms | 1.33 s | 296.32 | 0.27 s |
| 10000 | 2 | 972 / 1000 | 135 ms | 1.28 s | 283.47 | 0.26 s |

[Run 1](benchmarks/worker-optimized-1.json) and [run 2](benchmarks/worker-optimized-2.json)
had zero failed requests, worker failures, duplicate assignments, invalid teams
or leftover players. Cold-start join latency varied considerably.

For comparison, `node load-test.mjs 100 1000 --original-schedule` runs the new
code with the old 1000 ms delay and ten-match cap. In the
[comparison run](benchmarks/worker-original-schedule.json) 10 of 100 matches
formed during the 1000-player join burst. The p95 wait to insert was 9.23 s.

### Historical worker baseline

| Players | Run | Matches | p95 join | p95 wait to tick | Players/s | Drain |
|---:|---:|---:|---:|---:|---:|---:|
| 100 | 1 | 10 | 791 ms | 1.39 s | 31.12 | 1.65 s |
| 100 | 2 | 10 | 1545 ms | 2.16 s | 23.25 | 1.32 s |
| 1000 | 1 | 100 | 355 ms | 14.23 s | 37.32 | 13.18 s |
| 1000 | 2 | 100 | 286 ms | 14.50 s | 36.60 | 14.25 s |

[Run 1](benchmarks/worker-baseline-1.json) and [run 2](benchmarks/worker-baseline-2.json)
had zero failed requests, invalid teams, duplicate assignments or leftover players.
No matches had been reported by the end of any join burst. Run 2 recorded 12
worker ticks during the 1000-player burst. This is consistent with workers
skipping the busy queue lock. The original runs stopped before the 10000-player stage.

## Play through a 5v5 test in PowerShell

Run from this folder with JDK 21.

```powershell
javac -d target/classes src/main/java/mm/*.java
java -cp target/classes mm.ConsoleApp
```

Choose **3**, enter **10**, then choose **5** to see both teams.
Choose **6** and pick the winner or simulate using the displayed odds.
Enter **1** to requeue with updated ratings. Use **7** for ratings and **8**
for session totals. **9** exits and discards all session data.

Use **1** for custom solo players or **2** for parties of 2–5. A ping over
100 ms excludes the whole party. **0** advances simulated time by 10 seconds
to widen the skill window. Only one match can be active at a time.

## Run tests and benchmarks

Use JDK 21 and Maven from the directory containing pom.xml.

```sh
mvn test
java -cp target/classes mm.Benchmark 42
```

If Maven is only available in the local Maven Wrapper cache, use PowerShell for the test step.

```powershell
$maven = Get-ChildItem ~/.m2/wrapper/dists -Recurse -Filter mvn.cmd | Select-Object -First 1
& $maven.FullName -o test
```

[Engine.java](src/main/java/mm/Engine.java) takes a queue snapshot, simulation second,
team size, ping cap and policy. The caller owns queue removal and rating updates.
FIFO fills teams in arrival order. Elo selects by distance from the oldest eligible
party's rating. Adaptive limits that search using a rating index and widens the
window with age and low supply. All three greedily fill the smaller team, breaking
ties by lower total strength. Parties receive a fixed synergy bonus. Adaptive
tries one equal-size party swap to minimize the estimated strength gap.
Pass team size to Rating.update for team games. The two-argument overload
assumes 1v1. The current ADAPTIVE policy uses a local logistic variance
approximation. Its gain multiplier rises from 1.5 to 2.1 between uncertainties
150 and 210. The base adjustment is capped at 65 points. PREVIOUS retains
the earlier algorithm without uncertainty-aware selection. UNASSISTED
retains the immediately preceding policy without accelerated calibration.

### Underestimated players and accelerated calibration

The API and console use ADAPTIVE. After each result, evidence becomes
94% of its previous value plus the player's outcome (1 or 0) minus the
team's predicted win probability, bounded between −5 and 5. The earliest
trigger is the fifth completed game. Losses reduce evidence and receive
only the normal rating update. No account is classified as cheating.

| After the base update | Minimum evidence |
|---|---:|
| Uncertainty below 150 | 3.5 |
| Uncertainty at least 150 and rating below 1500 | 1.45 |
| Other provisional players | 3.1 |

On qualifying wins the bonus closes up to 40% of the distance below
the 1500 starting rating. Evidence of 3.1 or higher also allows 12
points regardless of rating. Total bonus is capped at 50 and scaled
down for expected wins. The maximum combined increase is 115.
These thresholds are heuristics tied to this rating scale. Team outcomes
alone cannot separate individual skill from the effect of strong teammates.

GET /api/players/{id} exposes `accelerating`, `rating.games` and
`rating.evidence`. Existing profiles start with zero tracked games and
evidence. Repeating a result does not increment either field. The console
shows the same history under option 7.

```powershell
java -Xmx512m -cp target/classes mm.Benchmark --audit 10000 50
java -Xmx512m -cp target/classes mm.Benchmark --audit 20000 100
```

The [50-seed replay](benchmarks/calibration-replay.csv) preserves all 100
prior baseline rows across both populations. The [100-seed validation](benchmarks/calibration-validation.csv)
below uses separate seeds 20000–20099. Means compare UNASSISTED → ADAPTIVE.

| Players | Underestimated MAE10 | MAE20 | True balance | Mean p95 wait | Initially accurate MAE20 |
|---|---:|---:|---:|---:|---:|
| 60 | 449.4 → 439.7 | 415.5 → 389.7 | 35.15% → 34.51% | 1.89 → 1.83 s | 35.05 → 34.81 |
| 500 | 438.9 → 428.9 | 398.6 → 380.3 | 36.95% → 37.28% | 1.00 → 1.00 s | 35.79 → 36.33 |

Counts below are unique player histories with at least one trigger or bonus
over 20 rounds. Controls started within 50 points of hidden skill. They
can drift during play, so their boost rate is a proxy for false positives.

| Players | Detected among 500-point underestimates | Boosted | Controls boosted | Provisional controls boosted |
|---|---:|---:|---:|---:|
| 60 | 130/300 | 129/300 | 35/2878 | 1/198 |
| 500 | 1125/2500 | 1122/2500 | 346/23979 | 25/1637 |

No duplicate assignments occurred. The detector missed more than half of
the deliberately underrated cohort. Balance changes varied by population.
On the original 50 seeds, 500-player balance moved from 37.46% to 36.97%
and MAE20 from 406.2 to 388.2. These simulations do not establish live
player detection accuracy.

### Earlier uncertainty and match quality evaluation

During selection and balancing, ratings with uncertainty above 100 are
partially pulled toward the initial 1500 rating. The weight on a player's
estimate is 1 / (1 + ((uncertainty − 100) / 180)²) above that threshold.
The stored rating stays unchanged until a result arrives. Team swaps
minimize the combined magnitude of the strength difference and 15% of
the uncertainty difference. Predicted odds account for both teams' rating
variance, assuming independent errors. These are simulation-tuned heuristics.

The [archived paired evaluation](benchmarks/skill-audit.csv) compared the
policies now called PREVIOUS and UNASSISTED.

The following are per-seed means for 50 held-out seeds (10000–10049), each
with 20 rounds. Tuning used seeds 300–311. Both policies replay identical
arrivals, hidden skills, party membership, pings and outcome draws.
New-player balance weights games by the number of initially uncertain
players in them. That group includes deliberately underestimated players.

| Players | True balance | New-player balance | Mean hidden gap | Mean absolute win probability error | MAE20 |
|---|---:|---:|---:|---:|---:|
| 60 | 30.93% → 33.44% | 27.80% → 30.20% | 71.75 → 67.42 | 9.66 → 9.07 pp | 380 → 394 |
| 500 | 34.88% → 37.46% | 29.05% → 31.23% | 67.46 → 61.39 | 9.24 → 8.45 pp | 375 → 406 |

True balance improved on 33 of 50 small-queue seeds and 41 of 50 larger
seeds. Mean new-player p95 waits fell from 1.68 to 1.34 seconds and from
1.02 to 1.00 seconds respectively. There were no duplicate assignments.
The underestimated cohort's stored ratings recovered more slowly in both
populations. Outcome Brier scores moved from 0.2499 to 0.2503 at 60 players
and stayed around 0.2499 at 500. Better hidden balance does not establish
better outcome calibration or reliable detection of underestimated players.

### Reading the benchmark

Each policy replays 20 rounds of 5v5 with the same arrivals, initial ratings,
duos, pings and seeded outcome draws. Players return with updated ratings.
Each round starts a fresh queue with arrivals in seconds 0–4 and ends after
second 14. Unmatched counts include parties exceeding the 100 ms ping limit.
Wait percentiles (median/p95/p99) cover matched players only.

Predicted and true report the share of games with 45–55% win odds under estimated
and hidden skills respectively. Gap is the average absolute difference between
hidden team strengths. Brier measures squared prediction error against sampled
outcomes. MAE20 is mean absolute rating error after 20 rounds for players starting
500 points below their hidden skill. Tick p95 and games/s time only the engine
call, vary by machine and include JVM warmup and quiet ticks.

Seed 42, 500 players per round, 10,000 entries total

| Policy | Games | Predicted | True | Gap | Brier | p95 wait | Unmatched | MAE20 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| FIFO | 916 | 19.7% | 17.9% | 118.0 | 0.2252 | 0 s | 840 | 453.4 |
| Elo | 916 | 78.6% | 33.2% | 71.2 | 0.2491 | 0 s | 840 | 470.0 |
| Previous | 915 | 98.1% | 33.9% | 65.2 | 0.2487 | 1 s | 850 | 348.7 |
| Unassisted | 916 | 97.6% | 35.8% | 62.7 | 0.2500 | 1 s | 840 | 437.2 |
| Adaptive | 916 | 97.6% | 39.0% | 60.9 | 0.2501 | 1 s | 840 | 375.8 |

### Historical adaptive tuning results

Mean of five runs before and after changing the window, swapping parties and
updating ratings based on team size. These seeds were used for tuning.

| Players | Hidden gap before → after | True balance before → after | MAE20 before → after |
|---|---:|---:|---:|
| 60 | 86.0 → 73.6 | 25.2% → 30.6% | 393.9 → 419.3 |
| 500 | 69.8 → 66.8 | 32.5% → 34.4% | 415.2 → 359.9 |

Reproduce the current runs in PowerShell after compilation.

```powershell
foreach ($seed in 42,100,999,2026,7) { java -cp target/classes mm.Benchmark $seed }
```

At 60 players only three players start 500 points below their hidden skill
per seed. Their recovery regressed and needs more independent trials.
These benchmark numbers cover only the in-memory algorithm. See the separate
worker load test above for backend measurements.

## Goal

Improve competitive fairness without sacrificing queue times or scalability. Demonstrate improvements with reproducible benchmarks, rather than claiming superiority over proprietary matchmakers such as Riot's without comparable data.

## Essential components

1. **Adaptive skill estimation:** probabilistic skill and uncertainty, faster calibration of new or underestimated players, robust rating updates, and party-strength handling. Avoid treating isolated strong performances as proof of smurfing or boosting.
2. **Candidate retrieval and team optimization:** indexed search, configurable team sizes, intact parties, balanced predicted win probability, and latency constraints.
3. **Adaptive queue management:** adjust soft matching windows based on wait time and player availability while preserving hard constraints.
4. **Distributed processing:** atomic player reservation, idempotent match creation, safe cancellation, and no duplicate assignment.
5. **Simulation and benchmarking:** deterministic workloads containing varied skill, uncertain ratings, premades, smurf-like behavior, latency, and population levels.

## Initial stack

- Java 21, Spring Boot
- PostgreSQL for durable rating and match history
- Redis for distributed queues and reservations
- Docker for local dependencies
- JUnit for tests; add load-testing tools when the core engine is ready

Keep algorithm code independent of persistence and HTTP. Start without unnecessary microservices, machine learning models, or feature-heavy UI.

## Validation

Compare identical seeded workloads against simple greedy and Elo-based baselines. Measure:

- match fairness and skill disparity
- predicted win probability calibration against actual simulated outcomes
- median, p95 and p99 queue times
- matchmaking compute latency and throughput
- rating calibration speed
- duplicate assignments and failed reservations

Initial engineering targets, subject to measured feasibility: most matches within a 45–55% predicted win probability range, under 100 ms computation at a defined load, equal or lower wait times than the baseline, no duplicate assignments, and eventually 100,000 concurrent simulated players.

## Build order

1. Implement and test the standalone deterministic matching core and baseline.
2. Implement simulation and benchmark reporting.
3. Add indexed candidate selection and adaptive rating/queue policy; compare results.
4. Introduce a constrained team optimizer only when measured trade-offs justify it.
5. Add API, Redis atomic reservation and PostgreSQL persistence.
6. Load test and improve bottlenecks based on evidence.

## Codex handoff

Start by creating a small working repository with an independently testable algorithm core, seeded simulation and baseline benchmarks. Work in incremental, verified steps. Keep the scope focused on the five essential components; do not build a game.

## Phases 6 and 7 — competitive candidate

The [paired benchmark report](benchmarks/competitive-comparison.md) compares the combined candidate with ADAPTIVE. Run from this directory with Java 21 and Node in PowerShell.

```powershell
javac -d target/replay src/main/java/mm/*.java
java -Xmx512m -cp target/replay mm.Season 30000 20 --compare | Set-Content -Encoding ascii benchmarks/competitive-season.csv
java -Xmx512m -cp target/replay mm.Benchmark --compare 10000 50 | Set-Content -Encoding ascii benchmarks/competitive-replay.csv
java -Xmx512m -cp target/replay mm.Benchmark --compare 20000 100 | Set-Content -Encoding ascii benchmarks/competitive-validation.csv
node competitive-report.mjs
```

The report generator checks all previous CSV rows and matching seed lists. The simulated queue clock excludes CPU time. These runs do not measure API throughput.

Use one Competitive instance per simulated season. Apply returning to raw priors after inactivity, project each ticket once, then call Engine.competitive. Pass each completed match once to finish with its unprojected priors. Only that result replaces individual ratings. Exact roster histories are in memory. Live distributed workers remain on ADAPTIVE pending durable history and better calibration results.

The candidate balances projected strength and uncertainty over legal splits of up to ten parties. It discounts evidence for established players repeatedly grouped with less certain partners, learns a bounded roster adjustment, and preserves total lobby rating. Season drift also includes hidden skill changes. Recipient bias is a signed cohort average. Outcomes alone cannot establish individual intent or performance.

At 500 players on day 100, recipient bias fell from +112.49 to +1.39 while recipient win rate rose from 60.70% to 61.52%. The policy limits rating transfer but the gameplay advantage remains. Validation error for underestimated players after 20 rounds increased from 380.28 to 419.98. Test alternative gain normalization separately before rollout.

## Phase 8 — individual performance

[Comparison with adaptive and competitive policies](benchmarks/phase8-comparison.md)

Run from this directory with Java 21 and Node in PowerShell.

```powershell
javac -d target/phase8 src/main/java/mm/*.java
java -Xmx512m -cp target/phase8 mm.Season 30000 20 --phase8 | Set-Content -Encoding ascii benchmarks/phase8-season.csv
java -Xmx512m -cp target/phase8 mm.Benchmark --phase8 10000 50 | Set-Content -Encoding ascii benchmarks/phase8-replay.csv
java -Xmx512m -cp target/phase8 mm.Benchmark --phase8 20000 100 | Set-Content -Encoding ascii benchmarks/phase8-validation.csv
node competitive-report.mjs --phase8
```

The report checks previous rows, paired seeds and season arrivals. PERFORMANCE starts with the competitive team update and combines it with a bounded correction based on observed contest wins versus predicted success against uniformly sampled opponents. Individual adjustments can change the total rating. The model caps effective sample size at 16 and allows a larger correction after repeated positive evidence. A player can outperform expectations even in a team loss. The calibration audit counts actual acceleration decisions as detections even when posterior confidence subsequently changes.

SimulatedScores generates 12 independent opponent draws per participant with a shared per-game form offset drawn from a normal distribution with standard deviation 75. These are synthetic opportunities, not paired kills and deaths. The generator uses hidden skill and the same logistic curve as the estimator. This is a favorable signal-quality scenario. Real role effects, uneven opponent exposure and missing events need validation before rollout.

The internal MatchApi.trustedResult Java method accepts a complete map of participant IDs to Performance.Score values from a trusted caller. An empty map retains ordinary result processing. It applies updates transactionally and ignores same-winner retries. The public HTTP result route remains winner-only. No real telemetry feed is connected. The internal method uses match-local history and the existing distributed matcher still uses ADAPTIVE. The season simulator retains roster history across games. The benchmark measures simulated queue time, not API latency.



