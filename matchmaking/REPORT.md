# Final evaluation and deployment decision

**Frozen for staging.** Local legacy schema migration passed. See the [freeze record](FREEZE.md) for verification and remaining gates. No deployment.

**Private staging only.** Freeze the Phase 25 server and preserve the research branch separately. No production rollout is approved. The server passes the bounded speed check. All three mixed quality goals remain open.

## Paired mixed simulations

| Version | Balanced % | Odds MAE pp | Skill MAE | Carry MAE | Partner bias | Brier |
|---|---:|---:|---:|---:|---:|---:|
| Server | 49.836 | 6.159 | 46.138 | 341.25 | +17.58 | .248948 |
| Refined | 52.904 | 5.802 | 43.188 | 199.57 | +18.27 | .248785 |
| Posterior | 53.875 | 5.717 | 40.742 | 169.58 | +38.69 | .249410 |
| Final experiment | 54.220 | 5.687 | 40.988 | 197.25 | +28.26 | .248625 |

The final experiment gained 4.38 percentage points of balance against the server. Probability error fell by 0.472 points (7.7%) and skill error by 5.15 MMR (11.2%). It remains 25.78 points below 80% balance, 2.687 points above the 3 point error boundary and 10.99 MMR above the 30 boundary. The latter two goals require strictly lower values. Against the previous posterior model, balance rose 0.35 points and probability error fell 0.031 points, but skill error increased 0.245 MMR. Partner bias improved versus posterior yet worsened versus the server. Only 12 recurring pairs were simulated. No conclusive fairness improvement.

Clean validation moved from 58.06% / 5.563 pp / 34.15 MMR on the server to 61.12% / 5.060 pp / 30.31 MMR. Posterior reached 63.53% / 4.784 pp / 30.95 MMR. Clean data still contains random player form and finite observations.

## Method and calculations

Seeds 57000001 through 57000006 each use 200 players and 25 simulated days. Each seed counts equally. Compare the same seeds across versions, then subtract before rounding. The final evaluation reused these seeds after correcting a neutral-report test failure, so it is not an untouched confirmation. Match rosters can change. No live player data or claims of production capacity.

- Balance = 100 times matches with hidden win probability between .45 and .55 inclusive divided by games.
- Odds MAE = 100 times the average absolute difference between predicted and hidden probability.
- Skill MAE = average absolute difference between final learned rating and hidden skill. Carry MAE restricts this to recurring underestimated players. Partner bias averages signed rating minus skill for their partners.
- Brier = mean squared difference between predicted probability and binary outcome. Lower is better. The small differences here do not establish statistical superiority.

Raw paired data in [server](checks/validation-release.csv), [refined](checks/validation-refined.csv), [posterior](checks/validation-posterior.csv) and [final](checks/validation-final.csv). The source workspace can reproduce these with final/validate.ps1 from optimizer.

## Five diagnostic scenarios

[Diagnostic data](checks/final-diagnostics.csv) uses earlier development seeds 53000001 through 53000006. Run node final/diagnostics/run.mjs from optimizer. Exact information is available only for diagnostic selection. Skill MAE always scores learned ratings.

| Final experiment | Balance % | Odds MAE pp | Skill MAE |
|---|---:|---:|---:|
| Mixed | 53.58 | 5.743 | 38.50 |
| Clean | 61.91 | 4.935 | 28.61 |
| Exact skill | 88.42 | 1.494 | 40.18 |
| Exact party effect | 54.45 | 5.701 | 40.08 |
| Clean with both exact | 95.49 | 0.090 | 29.40 |

The large exact-skill gain points to rating uncertainty as the main constraint. The experiment uses simultaneous approximate roster updates, a one-match retrospective correction, an empirical prior pooled from established players and a separate repeat-party discount on indirect evidence. Missing individual reports use pre-match ratings for the joint calculation to avoid counting team results twice. The extra state is simulation-local and needs persistence, bounded retention and cross-roster lookup before any service integration. No further synthetic tuning is planned.

## Release checks and operational gates

- 42 selected server Java tests, 8 Node tests and 24 isolated candidate Java tests passed. These suites overlap. No long benchmark, endurance or load test ran.
- [Short timing](checks/final-speed.csv) on Java 21 C1, 256 MiB heap, 12 warmups and 31 timed calls saw median 2.955 ms and p95 5.240 ms for 50 matches from 500 solo players. The median goal is under 5 ms. Excludes network, storage, queue delay and rating updates.
- Verify the archive against a separately trusted digest. Extract into a new directory, run the [README](README.md) checks, provision isolated credentials and follow [PHASE25](PHASE25.md). Keep listeners private. Record the previous verified archive, project name, database backup and restore test before any migration.
- Live PostgreSQL and Redis integration, staging startup, authenticated smoke testing, restore rehearsal and capacity validation remain unverified in this pass. Require healthy replicas, passing role checks, successful enqueue through match completion and telemetry, and fresh monitoring before traffic. Block rollout on failure or stale data.
- Obtain explicit production approval. Start with limited traffic and review error rates, queue wait, partner bias and calibration against the prior version. On regression drain traffic and stop the supervisor. Restore the previous verified package for a compatible schema or follow [database recovery](PHASE23.md) and reconcile writes. Hidden skill requires simulation or independently evaluated labels.

## Final bounded profiling pass

The new archive supersedes the timing measurement above. The historical release archive remains unchanged. The existing estimator is retained. The optimization removes 126 x 5 x 50 redundant party-size reads for 50 solo games. There is no change to scoring or member iteration order. Solo masks already have the right population. Party masks still require explicit counting.

| Local measure | Before | Optimized |
|---|---:|---:|
| Median of match medians | 1.5447 ms | 1.3888 ms |
| Median of match p95s | 3.7107 ms | 2.6120 ms |
| Allocation per matchmaking call | 508624 bytes | 508624 bytes |
| Median of rating medians for 50 games | 0.7364 ms | 0.7200 ms |
| Median of rating p95s | 1.0165 ms | 1.6091 ms |

[Paired measurements](checks/profile-paired.csv) use alternating order, three pairs, Java 21 C1, 256 MiB heap, 12 warmups and 31 timed calls per path. Engine median fell 10.1% and improved in all three pairs. Ratings were unchanged in code. Rating tail times varied and increased in aggregate. CPU counters were coarse. Each matching measurement window saw one collection and ratings saw none. These small samples do not establish sustained throughput or a rating regression. Reproduce from the source directory with ./checks/profile.ps1 and the adjacent optimizer/engine baseline.

All 150 deterministic replays over team sizes one through five matched including parties and ties. All 64 selected Java tests passed including backend lifecycle, rollback and parallel worker tests. The localhost gateway smoke produced 403 for missing credentials and 201 for authorized synthetic player creation (115 ms gateway duration for one request). This is not an API latency distribution.

PostgreSQL snapshots showed no deadlocks or waiting locks. Historical temp files stayed at 485 across the two observations. The legacy public queue lacked solo_id during profiling. The subsequent verified migration resolved this locally. EXPLAIN on an empty transactional replica of the relevant columns with sequential scans disabled used the ordered index without sorting. This verifies index compatibility only. Verify the actual target schema and plan before enabling workers. Redis had zero evictions, rejected connections and blocked clients. Its six historical slow entries were ZADD/ZREM at 10 to 21 ms. The count remained six at the second snapshot. No database or Redis tuning was justified. Worker saturation and production capacity remain unmeasured.

No deployment, long benchmarks or load tests. The original readiness audit applies to the earlier archive. Repeat operational checks on staging before any rollout.

