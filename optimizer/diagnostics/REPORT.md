# Five matchmaking diagnostics

Run node diagnostics/run.mjs from the optimizer directory with JDK 21 and Node 24. The script instruments a temporary copy of the frozen Phase 25 engine and removes it when done. It compares all 12 baseline and clean CSV rows with the prior paired12 reference, checks participation accounting and verifies the intact-party feasibility bound. Repeating with the cohort audit produced the same results.csv byte for byte.

Six paired seeds 53000001–53000006, 200 players per seed, 25 simulated days, 9,456 games across five scenarios. Figures are unweighted seed means. Players and schedules are paired. Team composition and therefore which players experience particular outcomes can change. These are simulated diagnostics, not live or load-test measurements.

| Scenario | Games | True balance | Probability MAE (pp) | Learned MMR MAE | Coverage |
| --- | ---: | ---: | ---: | ---: | ---: |
| Current mixed | 1891 | 47.86% | 6.294 | 45.79 | 85.17% |
| Clean reports | 1892 | 58.42% | 5.538 | 32.74 | 85.21% |
| Exact skill | 1892 | 88.42% | 1.494 | 47.76 | 85.21% |
| Exact synergy | 1890 | 49.81% | 6.200 | 46.16 | 85.12% |
| Clean + exact skill + exact synergy | 1891 | 95.49% | 0.090 | 32.27 | 85.17% |

True balance means a simulator win probability between 45% and 55%. Targets are at least 80% true balance, below 3 percentage points absolute prediction error and below 30 points end-of-season learned rating MAE. Queue wait P95 was 2 simulation ticks throughout. The oracle cases diagnose missing information. They do not represent deployable improvements.

Clean removes corruption, missing reports and fabricated perfect reports. Random form and finite opportunities remain. Exact skill substitutes current hidden skills and zero skill uncertainty at team selection while keeping normal party modeling. Exact synergy substitutes the simulator party contribution after correcting for the engine's shrinkage and default bonus. All runs retain the usual latency adjustment, which differs slightly from simulator truth. Even in oracle runs the separate learned rating is scored without copying the answer into it. Oracle match inputs have zero skill error by construction. Changes to match selection, expected results and confidence also affect subsequent updates.

## Attribution

Rescoring the same current teams, without changing a single assignment, lowers probability MAE from 6.294 pp to 1.505 with true skill, 6.142 with true party effects, and 0.090 with both. The dominant information bottleneck is skill estimation. The effects overlap and should not be added.

Of 984 current imbalanced matches, 858 had a legal balanced split of the same ten players using true strengths and keeping every party intact. The other 126 required different lobby membership or relaxed constraints. The mean fixed-lobby upper bound was 93.34%. With combined ideal information the optimizer found a balanced split whenever one existed. All 85 remaining imbalanced matches in that case lacked a legal balanced split. The separate soloCeiling comparison removes party bonuses and treats everyone as solo. It is a counterfactual only.

## Rating errors by group

| Group | Players across seeds | Current MAE | Clean MAE |
| --- | ---: | ---: | ---: |
| Established | 935 | 36.07 | 28.83 |
| New | 241 | 70.69 | 39.66 |
| Underestimated recurring carry | 12 | 325.17 | 212.38 |
| Recurring partner | 12 | 23.30 | 18.36 |

New players account for about 48% of the aggregate error removed by clean reports. The simulated carry group is severe but very small. Clean reports still leave new and carry players above target. Focus on learning provisional skills from incomplete reports and persistent party evidence. Validate against established-player regressions. These experiments cannot isolate the individual effects of noise, missing reports and deliberate inflation or establish a live-player performance guarantee.

