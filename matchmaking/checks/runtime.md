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



