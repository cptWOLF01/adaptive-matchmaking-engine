# MatchForge

Competitive matchmaking for ranked games. The Java server groups players while keeping parties intact. PostgreSQL stores match and rating history. Redis indexes the queue. An offline optimizer evaluates candidate rating policies against simulated seasons.

**Phase 25 is frozen for staging.** No production rollout has been approved. See the [freeze record](matchmaking/FREEZE.md), [readiness audit](matchmaking/READINESS.md) and [performance and quality report](matchmaking/REPORT.md). The experimental policies remain separate from the server.

## Build and check locally

Install JDK 21, Maven and Node.js 24. From the repository root run the following commands. They do not deploy a service.

~~~sh
cd matchmaking
mvn -B -Pphase25 package
node --test phase13.test.mjs phase14.test.mjs phase23.test.mjs phase24.test.mjs
node phase25-release.mjs pack target/local-release
node phase25-release.mjs verify target/local-release
~~~

Use a fresh output directory for each pack. Docker Compose is required for backend integration checks. Follow the [operator guide](matchmaking/PHASE25.md) for isolated database setup, credentials, integration tests and rollback. The legacy public migration is specific to the original local database.

## Project guide

- [Matchmaking server](matchmaking/README.md) includes the API, workers, SQL schema, dashboards and tests.
- [Offline optimizer](optimizer/README.md) includes the learning policy and evaluation sandbox. Run node --test tests.mjs from optimizer.
- [Model experiments](optimizer/ml/README.md) document optional Python dependencies.
- [Paired measurements](matchmaking/checks/profile-paired.csv) summarize bounded local profiling. These timings do not measure production throughput.

Keep secrets, player records, database dumps and optimizer state out of Git. Historical load outputs and compiled releases are excluded.
