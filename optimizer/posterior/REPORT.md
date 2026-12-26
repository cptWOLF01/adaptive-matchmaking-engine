# Skill estimation experiment

Experimental only. Run from optimizer with node posterior/diagnostics/run.mjs and then ./posterior/validate.ps1. The latter replays the reported validation seeds. Use new seeds for future selection. No deployment or optimizer guardrail changes.

The estimator integrates latent form before converting back to skill, approximates opponent uncertainty by variance matching, discounts missing-report team credit and uses a bounded reverse likelihood gradient from opposing reports. Repeated parties discount shared outcomes more than individual performance. These are approximations inspired by [TrueSkill](https://www.microsoft.com/en-us/research/publication/trueskilltm-a-bayesian-skill-rating-system/), [TrueSkill 2](https://www.microsoft.com/en-us/research/publication/trueskill-2-improved-bayesian-skill-rating-system/) and [Glickman](https://www.glicko.net/ratings/glicko.pdf). The form SD of 75 matches the simulation design. Real telemetry would need independent calibration. Opponent events have no individual target IDs, so credit is shared approximately and may be correlated with other evidence.

Six paired seeds 53000001 through 53000006, 200 players each, 25 simulated days. Equal seed means. Four variants explored on these seeds. Each cell compares refined to posterior.

| Scenario | True balance % | Probability MAE pp | Skill MAE |
|---|---:|---:|---:|
| Mixed | 51.52 → 50.69 | 6.140 → 5.853 | 40.03 → 39.44 |
| Clean | 60.41 → 60.78 | 5.168 → 4.902 | 30.92 → 28.92 |
| Exact skill for selection | 88.42 → 88.42 | 1.494 → 1.494 | 41.94 → 40.41 |
| Exact party for selection | 52.94 → 54.83 | 5.877 → 5.604 | 41.26 → 39.46 |
| Clean and both oracles | 95.49 → 95.49 | 0.090 → 0.090 | 30.49 → 29.30 |

Fresh validation uses 56000001 through 56000006 with the same size and duration.

| Scenario | True balance % | Probability MAE pp | Skill MAE |
|---|---:|---:|---:|
| Mixed | 52.54 → 55.71 | 5.853 → 5.696 | 41.85 → 40.24 |
| Clean | 62.03 → 63.57 | 4.865 → 4.688 | 29.15 → 29.65 |

Mixed improvements by seed were 6/6, 5/6 and 3/6 respectively. Mixed carrier MAE fell from 220.05 to 156.98 but partner signed bias increased from +7.28 to +36.58. Only twelve recurring pairs. Mixed Brier worsened from .24941 to .24975, clean from .24931 to .24994. These measure realized results separately from hidden probability error. All 24 focused correctness tests passed. No long tests. Keep the prior version pending improved attribution and replication. No mixed target met (at least 80%, under 3 pp, under 30).
