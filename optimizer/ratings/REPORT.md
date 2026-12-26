# Five rating improvements — candidate evaluation

The candidate is in optimizer/ratings/engine/Robust.java. Only the calibrated estimator changed. The release and the optimizer's frozen reference remain untouched. This candidate did not pass the clean-feed regression gate. It is for evaluation only.

## Changes

1. Integrate a Gaussian prior and fractional binomial likelihood on 33 support points over four standard deviations either side of the prior center. Use the resulting posterior mean and variance.
2. Players above 100 uncertainty receive more individual evidence weight and retain uncertainty after clipped or surprising early observations.
3. Accelerate positive corrections only after accumulated evidence, a corroborating win and a trusted, non-perfect performance. Keep the final movement bound including shared correction.
4. Discount small samples and extreme reports, allow more label noise for provisional ratings and retain streak/risk protections. Missing reports still fall back to the team result.
5. Discount the shared team contribution more than direct individual observations for established players in repeated, uneven parties. No simulator labels or hidden skills enter the estimator.

## Same five diagnostics

Six seeds 53000001–53000006, 200 players, 25 simulated days. The same eligibility, scoring, queue, schedule and oracle instruments were used. Metrics are unweighted seed means. Each cell lists previous then candidate. Probability error is in percentage points. The true-balance band is 45–55%.

| Scenario | True balance % | Probability error | Learned MMR MAE |
| --- | ---: | ---: | ---: |
| Mixed reports | 47.86 → 51.03 | 6.294 → 6.036 | 45.79 → 43.00 |
| Clean reports | 58.42 → 56.65 | 5.538 → 5.605 | 32.74 → 33.65 |
| Exact skill | 88.42 → 88.42 | 1.494 → 1.494 | 47.76 → 46.06 |
| Exact party contribution | 49.81 → 50.23 | 6.200 → 5.942 | 46.16 → 43.78 |
| Clean plus both oracles | 95.49 → 95.49 | 0.090 → 0.090 | 32.27 → 32.19 |

Candidate total was 9,455 games across all five scenarios. The mixed scenario still matched 1,891 games, with mean coverage 85.17% and P95 wait two simulation ticks. Perfect skill replaces only selection inputs. The rating error in those rows measures the separately learned estimate. These rows are diagnostics and cannot qualify the system for promotion.

Mixed-report MAE by group: established 36.07 to 35.93, new 70.69 to 60.70, recurring underestimated carries 325.17 to 256.87, partners 23.30 to 25.25. With clean inputs, new-player MAE increased from 39.66 to 44.39 and partner MAE from 18.36 to 36.76. Each recurring group has only twelve players. Attribution for those groups needs more evidence.

## Independent check

Development used seeds 701–703. After fixing the estimator, six untouched seeds 54000001–54000006 produced the following results.

| Scenario | True balance % | Probability error | Learned MMR MAE |
| --- | ---: | ---: | ---: |
| Mixed | 51.27 → 53.44 | 6.041 → 5.822 | 46.10 → 45.06 |
| Clean | 59.86 → 62.50 | 5.452 → 5.029 | 33.607 → 33.610 |

All three mixed-report changes were favorable in both sets of seed averages. The 80%, below 3 pp and below 30 targets remain unmet. Small simulated samples cannot establish real-world effectiveness. The bundle was tested jointly, so effects cannot be credited to individual changes. The grid increases post-match computation. There was no load test, long benchmark or production deployment.

## Reproduce

From the optimizer directory with Node 24 and JDK 21 run node ratings/diagnostics/run.mjs. The reference CSV and JSON in diagnostics remain the comparison point. To repeat the fresh-seed checks in PowerShell run the following from optimizer.

    javac -d state/prior engine/*.java ratings/QualityCheck.java
    javac -d state/candidate ratings/engine/*.java ratings/QualityCheck.java
    java -Xmx192m -XX:TieredStopAtLevel=1 -cp state/prior mm.QualityCheck 54000001 6 MIXED CLEAN
    java -Xmx192m -XX:TieredStopAtLevel=1 -cp state/candidate mm.QualityCheck 54000001 6 MIXED CLEAN

23 focused Java tests passed in an isolated copy of the Maven project with candidate Robust.java and RatingEvidenceTest.java. The test selection was CalibrationRecoveryTest, RobustTest, CompetitiveTest, PerformanceTest, SeasonTest and RatingEvidenceTest. The archive contains the simulation sources, diagnostics, measurements and extra regression test. The Maven repository is separate.
