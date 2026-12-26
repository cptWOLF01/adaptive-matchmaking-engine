# Phases 18–20

The phase20 build is cumulative. It retains Phase 15 telemetry and private review. The Phase 16 and 17 tools still run offline. Use JDK 21, Maven, Docker Compose and PowerShell.

## Local ranked server

```powershell
docker compose up -d --wait
mvn -Pphase20 "-Dbackend=true" "-Dtest=RankedApiTest,FairTeamsTest,IntegrityApiTest,IntegrityTest,EngineTest" package
$env:MM_TELEMETRY_KEY = [guid]::NewGuid().ToString("N")
$env:MM_INTEGRITY_KEY = [guid]::NewGuid().ToString("N")
$env:MM_RANKED_KEY = [guid]::NewGuid().ToString("N")
java -jar target/engine-phase20.jar --spring.profiles.active=phase20
```

These temporary keys are for local use. Keep them separate and private. Preserve the ranked key for the admin terminal. The standalone profile treats the entire queue as ranked. Startup adds the competition tables and starts season 1 only on first installation. Existing matches without a season assignment remain unranked.

For sharding, stop previous services and run these commands instead of the Java launch. Use the same build and environment variables.

```powershell
docker compose --profile phase14 up -d --wait
node phase20-server.mjs plan
node phase20-server.mjs init
node phase20-server.mjs serve
```

The manifest defaults to phase14.json. Each /ranked partition has independent standings, policy and rollout history. Casual partitions keep the previous matcher and integrity workflow. Prefix the API path with the region and mode, for example /local/ranked/api/ranked. Use the same launcher for every service in a partition.

## Phase 18 — compare and roll out

In the admin terminal, set MM_RANKED_KEY to the server's ranked key. Use a private management network and protected transport outside localhost.

```powershell
$root = "http://127.0.0.1:8091/api/ranked"
$admin = @{"X-Ranked-Key"=$env:MM_RANKED_KEY}
$state = Invoke-RestMethod "$root/rollout" -Headers $admin
$state.policy
$state.history | Format-Table
```

The default 0% stage computes an alternative for the same ten players while preserving the original match. The server assigns each match a random bucket from 0 to 99. At 5%, buckets 0–4 receive a changed team split only when the candidate passes all guards. The assignment, revision, expected win-probability gaps from 50%, and composition penalties are saved with the reservation. Retries return the existing game. History groups by revision and whether the candidate actually ran live. Brier scores use only the played teams. These groups differ in eligibility, so a raw outcome comparison cannot establish a causal effect.

Stages are -1 (off), 0 (shadow), 5, 25, 50 and 100. Promotion requires an explicit request for the next stage. Each positive step needs at least 20 finished, improved matches from the current revision, with average gap increase no greater than 0.005. After shadow, only applied candidates count. This gate is a minimum check. Review actual outcomes before advancing. A stale revision or failed gate returns HTTP 409.

```powershell
# Advance from shadow only after reviewing the current evidence.
Invoke-RestMethod "$root/rollout?revision=$($state.policy.revision)&percent=5" -Method Put -Headers $admin
```

To disable candidate computation immediately for future reservations, use the following command. Use 0 instead of -1 to keep shadow comparisons. Downgrades can skip stages. In-flight games retain their original teams.

```powershell
$state = Invoke-RestMethod "$root/rollout" -Headers $admin
Invoke-RestMethod "$root/rollout?revision=$($state.policy.revision)&percent=-1" -Method Put -Headers $admin
```

## Phase 19 — placements and standings

Use the existing queue and authenticated telemetry flow. Each player starts a season at 1,000 ladder points. Each result changes points by rounded 32 × (outcome minus pregame win probability), doubled through game five. Points have a floor of zero. Seasonal points never replace hidden matchmaking ratings. A player first appears after a completed result. The leaderboard excludes players until they complete five placements. Equal points share rank, with player ID ordering the ties.

| Tier | Points after placements |
| --- | --- |
| Bronze | 0–999 |
| Silver | 1,000–1,199 |
| Gold | 1,200–1,399 |
| Diamond | 1,400 and above |

```powershell
Invoke-RestMethod "$root/seasons"
Invoke-RestMethod "$root/players/1?season=1"
Invoke-RestMethod "$root/leaderboard?season=1&limit=25&offset=0"
```

The public leaderboard accepts limits of 1–100. To start a fresh season, supply the current season ID. This changes live standings for future matches. Only run it when intending a rollover.

```powershell
Invoke-RestMethod "$root/seasons?current=1" -Headers $admin -Method Put
```

An outdated current ID returns 409. A match belongs to the season in which it was reserved. Archived standings settle when outstanding reaches zero. The standings update, game completion, integrity history and hidden ratings share a transaction. Replaying an acknowledged result cannot award extra points.

## Phase 20 — solo and premade fairness

The candidate considers whole-party splits of the existing 5v5 lobby using the matcher's projected skill, roster experience, uncertainty and ping. It minimizes three times the solo-count difference plus four times the largest-party-size difference plus the difference in counts of premade teammate pairs. All differences are absolute.

A change must reduce that penalty without increasing either the solo-count or largest-party gap. It must stay within 40–60% predicted win probability and add at most one percentage point of imbalance. Team-average ping and uncertainty gaps can increase by at most 5 ms and 20 rating units respectively. Lower predicted imbalance breaks ties. Balanced lobbies skip enumeration. A five-stack facing five solos cannot be repaired within those ten players. The original teams remain when no qualifying split exists.

The optimizer does not hold tickets for a different lobby or change queue eligibility. The weights, placement rules and rollout gates are initial engineering defaults. Live fairness, rating distribution, throughput and latency have not been validated by these correctness checks.
