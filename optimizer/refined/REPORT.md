# Bayesian and party-credit revision

This is an evaluation candidate, not a production update. Only engine/Robust.java changes relative to the previous candidate. The calibrated path estimates the probability of a degraded feed by comparing two likelihoods for pregame ratings and observed role counts. Perfect claims are excluded from that comparison. Sparse data increases prior suspicion, and uncertain priors reduce the influence of each likelihood ratio. This assumes missingness can indicate corruption and should be checked with real telemetry. No simulator labels enter the estimator.

For each player, repeated mismatched party exposure reduces the shared result credit by up to 100% and the weight of direct reports by up to 60%. The shared correction clips individual contributions and discounts transfer to exposed partners. The grid posterior adjusts its observation noise and provisional uncertainty floor with estimated feed quality. Existing role, streak, trust and movement guards remain.

## Five paired diagnostics

These are unweighted averages across seeds 53000001–53000006, 200 players, 25 simulated days per seed. There were 9,455 simulated matches in this revision. The participation schedule, hidden skill process, selection rules and target definitions are unchanged. The earlier six seeds helped select among revisions. Use the independent results below to assess generalization.

| Scenario | True balance % | Probability MAE in percentage points | Learned rating MAE |
| --- | ---: | ---: | ---: |
| Mixed | 51.03 → 51.52 | 6.036 → 6.140 | 43.00 → 40.03 |
| Clean | 56.65 → 60.41 | 5.605 → 5.168 | 33.65 → 30.92 |
| True skill available | 88.42 → 88.42 | 1.494 → 1.494 | 46.06 → 41.94 |
| True party effects available | 50.23 → 52.94 | 5.942 → 5.877 | 43.78 → 41.26 |
| Combined ideal | 95.49 → 95.49 | 0.090 → 0.090 | 32.27 → 30.49 |

The arrows compare the previous candidate to this revision. The original release clean reference was 58.42%, 5.538 pp and 32.74. This revision reverses the original clean regression on these seeds. Mixed coverage changed from 85.1673% to 85.1221%, one fewer match. P95 wait remained two ticks. Mixed partner MAE fell from 25.25 to 21.49 and clean partner MAE from 36.76 to 19.70. Each partner cohort has just twelve players. The ideal rows supply truth at selection only and separately track the learned estimate. They cannot establish real-world target attainment.

## Independent comparison

Six untouched seeds 55000001–55000006. Same population and duration, with both telemetry modes. No changes after this check.

| Model | Mixed balance | Mixed error pp | Mixed rating MAE | Clean balance | Clean error pp | Clean rating MAE |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Original release | 46.40% | 6.806 | 49.35 | 56.43% | 5.792 | 35.13 |
| Previous candidate | 48.02% | 6.479 | 45.83 | 58.39% | 5.606 | 35.02 |
| Revision | 47.87% | 6.466 | 46.38 | 57.46% | 5.693 | 32.09 |

The revision outperformed the original release on the three averages in both scenarios. It did not consistently outperform the previous candidate. Clean carry MAE rose from 153.58 to 311.70 versus the previous candidate. Although the cohort is small, this is a material caveat. Mixed rating MAE and balance also regressed slightly against that candidate. None of the three targets passed on ordinary mixed data (at least 80% within 45–55%, prediction error below 3 pp and rating MAE below 30). Retain the original engine pending better evidence.

## Verification

23 focused tests passed in an isolated copy of the Maven project. No long benchmarks, load tests, or deployment. Use JDK 21, Node 24 and PowerShell from the extracted archive root. Run node refined/diagnostics/run.mjs to reproduce the five scenarios and ./refined/validate.ps1 for the paired validation. The original results are in diagnostics, previous results in ratings/diagnostics, and this revision in refined/diagnostics. The validation CSV files are in refined. The Maven repository is separate.
