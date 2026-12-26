# Matchmaking server | Optimized Phase 25 release

## Run the package

Extract the ZIP into a new directory. Read PHASE25.md for prerequisites, access policy, database migration and rollback. No credentials are included. Use Java 21+, Node 22+ and Docker Compose on a private host. For a fresh installation, provide the six independent service secrets listed in PHASE25.md and a stable COMPOSE_PROJECT_NAME. From the extracted directory run these in order, stopping if any command fails.

    node phase25-release.mjs verify
    node phase25-server.mjs plan
    node phase25-release.mjs init
    node phase25-release.mjs serve

Never initialize over a running deployment. Preserve your PostgreSQL password and volume configuration on upgrades. The gateway trusts a game backend for player identity and consent. This is a backend package. The operator dashboard is at http://127.0.0.1:8093/ after startup.

## Revised algorithm and quality results

This build changes the competitive party projection, the calibrated telemetry model and the implementation of the team search. It has the same APIs and rating storage. Party projections add 20 rating points per additional teammate on top of the existing coordination allowance. Excess latency above 40 ms costs 0.5 projected points per millisecond. Individual ratings do not store these bonuses. The calibrated model raises the symmetric event error allowance from 4.5% to at most 12% as uncertainty rises from 60 to 160. Both the observation expectation and its derivative change. These are simulation-tuned parameters. The changes affect baseline matching and rating updates directly. The team-split shadow gate does not gate them.

The main evaluation uses six previously untouched seeds 8401 through 8406, 200 players per seed and 25 simulated days. The existing mixed scenario includes noisy, missing and inflated individual telemetry. True balance means hidden win probability in the 45–55% range. Each metric is the unweighted mean across seeds. The original queue, hidden skills, simulation rules, eligibility limits and evaluation thresholds were unchanged.

| Mixed telemetry | Prior | Tuned | Target |
| --- | ---: | ---: | ---: |
| True balance | 47.03% | 48.52% | at least 80% |
| Mean absolute win probability error | 6.570 pp | 6.285 pp | below 3 pp |
| Mean absolute rating error | 46.76 | 46.14 | below 30 |
| Brier score | 0.24999 | 0.25041 | lower is better |
| Total matches | 1916 | 1915 | |
| Mean P95 wait in simulation ticks | 2 | 2 | |

With clean telemetry, true balance went from 55.54% to 58.45%, probability error from 5.82 to 5.50 pp and rating error from 32.91 to 33.58. The clean rating error and mixed Brier score regressed. The three original tuning seeds (71–73) gave 49.74% to 54.36% true balance, 6.38 to 5.97 pp prediction error and 47.30 to 44.96 rating error. Those results informed tuning. The independent results above are the stronger evidence. Six seeds cannot establish that small changes generalize. No performance claim against external systems follows.

## Short timing comparison

Median engine time per 500 players fell from 2.176 ms to 1.566 ms (28.0% lower). The median p95 fell from 5.700 ms to 2.331 ms. Allocated bytes per call fell from 574,776 to 508,624. All three tuned medians were below the 5 ms target. All 74 Java correctness tests passed.

The core search uses the first validated member ID as a party key, precomputes 126 distinct 5v5 solo splits and checks ping during duplicate detection. The benchmark uses separate JVMs with Java 21, C1 compilation, a 256 MiB heap and the same fixed 500-player solo queue. Each of three pairs reverses order relative to the previous one. Each process performs 12 warmups and 31 timed calls, each producing 50 matches. Figures summarize the median of three run medians, median of p95 values and bytes allocated by the current thread. Hardware scheduling varies. Compare this run with its paired baseline instead of the historical 5.36 ms. Match output hashes agreed. Engine time excludes API, Redis, database and queue waiting.

## Verification

Run the correctness suite from the source workspace with Maven. The checks folder includes raw results for both builds. Use the same commands for the old and new release classes to reproduce the bounded comparison.

    javac -cp target/classes -d target/runner checks/QuickCheck.java checks/QualityCheck.java
    java -Xmx256m -XX:TieredStopAtLevel=1 -cp "target/runner;target/classes" mm.QuickCheck
    java -Xmx256m -XX:TieredStopAtLevel=1 -cp "target/runner;target/classes" mm.QualityCheck 8401 6 MIXED CLEAN

The previous classes are retained locally in target/tuning/reference.jar. The first line of each check CSV is the timing summary. The validation CSV files start with the header row. No long benchmarks, load tests, endurance runs or production deployment were performed. This is a candidate for controlled evaluation. Only the timing goal passed.

