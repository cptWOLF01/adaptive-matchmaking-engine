# Four-model matchmaking experiment

The ml directory is a separate experiment within the optimizer. It leaves the original bandit, SQLite history, frozen Java sources, scoring rules and live system unchanged. The bandit's eight past trials are separate from these twelve. Run the commands from the optimizer directory with JDK 21, Node 24 and Python 3.14. On Windows use the full path to python.exe if the python alias is unavailable.

    python -m pip install --only-binary=:all: -r ml/requirements.txt
    node --test tests.mjs
    python ml/tests.py
    python ml/experiment.py newrun

The last command starts a new twelve-cycle study. Supply an unused alphanumeric run ID. It needs no production credentials. Runs are saved under ml/runs. Each uses a temporary Java workspace, limited heap, stripped child environment and a 30-second subprocess timeout. This is process isolation for trusted code. Nothing is deployed. Timing varies and influences optimization, so re-running may produce different proposals. The paired12 directory contains the recorded study. The tests check the pinned source hash, replay the scoring of the archived comparison, check seed separation and verify that changing rewards changes the search.

## Models

* Bayesian skill estimation uses one approximate Gaussian posterior update per result. It applies a Newton step to a weighted logistic likelihood with prior precision and party credit, retaining the previous evidence tracking and team conservation constraints.
* An extended Kalman filter uses the team posterior as its starting state, adds random-walk variance and assimilates role telemetry through a local logistic derivative. Joseph covariance accounts for the trust-discounted gain. Existing movement caps, streak checks and shared corrections remain.
* LightGBM 4.6.0 fits 20 binary trees on 3,177 simulated games and their mirrored perspectives. Labels are win/loss only. Nine pregame contrasts cover base odds, party pairs, skill total, uncertainty, latency, rating evidence, experience and high/low ratings. Hidden simulator skill and true win probabilities are excluded. A Java tree evaluator checks 64 predictions against Python within 1e-11. It blends symmetric tree odds with the original estimate after teams are formed. This influences subsequent rating updates and matches. It does not directly rerank alternative teams.
* Gaussian-process Bayesian optimization selects four settings jointly. Three initial points precede nine expected-improvement proposals. Each fits a Gaussian process on prior rewards with a radial basis kernel. Acquisition compares local and global proposals. The policy is learned within the run, without changing the independent bandit's history.

## Protocol and decision

Training seeds 50000001–50000010 are separate from the three fixed search seeds starting at 51000001. Each search cycle runs both clean and mixed reports for 25 simulated days with 200 players per seed. Each candidate uses the same correctness checks, performance probes and policy.mjs gates as the incumbent. A passing candidate would require six additional validation seeds. None passed the search gate, so the highest search quality component (cycle 12) was measured for diagnosis only on seeds 53000001–53000006. Those final seeds never guided selection. The original configuration remains retained. Favorable search measurements do not establish an improvement.

| Mixed telemetry, mean across six fresh seeds | Original | Cycle 12 | Goal |
| --- | ---: | ---: | ---: |
| True balance, within 45–55% | 47.865% | 48.200% | at least 80% |
| Absolute probability error | 6.294 pp | 6.345 pp | below 3 pp |
| Rating absolute error | 45.787 | 45.799 | below 30 |
| Coverage | 85.1677% | 85.1673% | no reduction |
| Median engine time, 500 players | 2.927 ms | 3.145 ms | below 5 ms |

Clean telemetry balance went from 58.416% to 55.291%, prediction error from 5.538 to 5.736 pp and rating error from 32.737 to 32.944. The study does not establish statistical significance or separate each model's effect. These simulations do not measure live performance. Inspect final.json for per-seed rows and timing, cycleNN.json for configurations, rewards, raw outputs and rejection reasons, training.json for provenance, model.txt for the LightGBM model and forest.txt for the Java tree representation.
