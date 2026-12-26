# Matchmaking optimizer

An offline contextual bandit for the Phase 25 Java matchmaking engine. This directory is a standalone project. The seven Java files under engine are a frozen copy of the tuned engine and simulator. No service, database server, third-party packages, game credentials or network calls are needed. The matching project is never written to.

## Start here

Use Node.js 24 and JDK 21 with java and javac on PATH. Extract the archive into a writable directory. Run from this directory.

    node --test tests.mjs
    node agent.mjs status
    node agent.mjs history 1
    node agent.mjs run 1

The supplied state includes three completed real-engine trials. A run continues from the persisted policy and champion. For a fresh experiment, copy the project without state into a separate directory. Do not edit the frozen files in place or convert their line endings. Use one writer per project.

    node agent.mjs run 3
    node agent.mjs watch

Run takes 1–100 episodes. Watch is opt-in and repeats after a 60-second pause until Ctrl+C or a harness failure. The feedback is from new local simulations, with no live monitoring of production players or servers. A synchronous Java subprocess may finish before shutdown. Keep the machine available and monitor disk use before leaving watch running. Episodes retain raw output in SQLite.

## What learns

1. Measure the incumbent on three new paired seeds, including clean and mixed telemetry. Each scenario uses 200 players and 25 simulated days. Check party integrity, duplicate detection, latency eligibility, repeatability and rating updates. Use 100- and 500-player queues for median and p95 timings and allocation measurements.
2. Select the largest normalized gap among the primary targets and scaling. Targets are 80% true balance, 3 percentage points prediction error, 30 rating error and 5 ms for 500 solo players. The scaling diagnostic checks for more than a sevenfold time increase from 100 to 500.
3. Choose a bounded one-step move in coordination, latency, learned synergy, uncertainty, telemetry noise or exposure. The bandit uses a separate value per bottleneck and action. Exploration probability is 20% with preference for unseen moves. Exploitation picks the highest estimated return, breaking ties randomly. Unseen moves start at zero.
4. After each completed episode update Q(context, action) by (reward - Q) / visit count. This changes future choices. Persist the proposal, parent version, observation, Q before and after, raw measurements, rejection reasons, seeds, reward and incumbent in a single SQLite transaction.
5. An eligible challenger repeats evaluation on six new seeds with execution order reversed. It must beat the incumbent and, after promotion, the original engine. The validation score cannot increase the training reward. Failed validation gets a fixed penalty. Each episode uses a disjoint seed range. These are independent synthetic samples from the same simulator, not an external player dataset.

## Safety and scoring

Training combines 70% mixed and 30% clean telemetry. Target-normalized deltas use weights of 30 for true balance, 20 for absolute probability error, 20 for rating error, 10 for queue wait and 5 for coverage. Two queue sizes each contribute 5 for latency and 2.5 for allocations with bounded influence. Correctness, coverage, games completed and wait are also hard gates. No worsening of any primary quality metric is accepted in either scenario. Brier deterioration above 0.0005, median time increases over 25%, p95 increases over 50% and allocation increases over 2% block promotion. A candidate over 5 ms must improve that timing. Quality must improve by more than 0.05 and net score must be positive. These timing tolerances accommodate measurement noise.

The agent can only select numeric values from a fixed list. Each cycle compiles trusted Java copies with typed numerical settings into a disposable directory. JVMs have a 192 MiB heap cap, a stripped environment and a 20-second timeout per invocation. This is process and workspace isolation, not an OS sandbox for untrusted Java. Never substitute untrusted source. Test, policy, harness, runner and engine fingerprints are pinned to the experiment. A mismatch stops learning. SQL triggers disallow changes to episode rows in ordinary operation. A host administrator can still change files or replace the database. Protect this directory accordingly.

A rejected candidate is discarded. The champion remains unchanged. A harness failure incurs -10 and stops the loop for investigation. An interrupted SQLite transaction cannot promote a partial result. Abrupt process termination may leave a disposable trial directory. Inspect full JSON records with node agent.mjs history or supply a single episode ID. History is not a substitute for a database backup.

## Human approval

There is no deployment command or production connection. Only a retained version can be exported, and the operator must supply its exact ID and explicit approval.

    node agent.mjs review 12 --approve-review-export

Replace 12 with the current retained version from status. Version zero cannot be exported. This creates a new state/review-12 directory with the three candidate Java source files and evaluation evidence. It never edits the parent repository. Inspect the diff, run the complete backend test suite and independent release checks, and obtain production authorization separately. Watch never exports.

## Included verification

Five deterministic policy checks passed. In a synthetic learning test the total reward over the first ten choices was -10 and the last ten totaled +8. This checks the learning rule only. The three supplied engine trials tested higher uncertainty weighting, a faster synergy update and higher report noise. All three failed a quality or reliability gate. The baseline remains version zero. No measured improvement to the deployed game can be inferred from these trials.
