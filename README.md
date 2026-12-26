<div align="center">

# ⚔️ Adaptive Matchmaking Engine

### Intelligent, Distributed & Skill-Based Competitive Matchmaking

![Java](https://img.shields.io/badge/Java-21-orange?logo=openjdk)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5.7-brightgreen?logo=springboot)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-17-blue?logo=postgresql)
![Redis](https://img.shields.io/badge/Redis-7-red?logo=redis)
![Docker](https://img.shields.io/badge/Docker-Compose-2496ED?logo=docker)
![Python](https://img.shields.io/badge/Python-ML-yellow?logo=python)
![Node.js](https://img.shields.io/badge/Node.js-24-green?logo=nodedotjs)
![Status](https://img.shields.io/badge/Status-Staging%20Ready-success)

A distributed matchmaking engine for competitive multiplayer games featuring
Bayesian skill estimation, party-aware team balancing, automated matchmaking
workers and an offline reinforcement learning optimizer.

[Overview](#-overview) •
[Architecture](#-system-architecture) •
[Performance](#-performance-benchmarks) •
[AI & ML](#-artificial-intelligence--machine-learning) •
[Installation](#-installation) •
[Testing](#-testing--validation)

</div>

---

## 📖 Overview

Adaptive Matchmaking Engine is a game-agnostic competitive matchmaking
system designed to create fair multiplayer matches while balancing player
skill, rating uncertainty, network latency, party composition and queue time.

The project explores the engineering challenges behind modern competitive
multiplayer matchmaking systems.

It combines statistical skill estimation, distributed backend architecture,
automated matchmaking workers and offline machine learning experimentation.

> **Current status:** Development frozen after Phase 25.
> Locally validated and prepared for staging. Production deployment is pending.

---

## 🏆 Project Highlights

| Achievement | Result |
|---|---:|
| Development phases implemented | 25 |
| Players per matchmaking benchmark | 500 |
| Matches generated per benchmark | 50 |
| Median matchmaking latency | **1.389 ms** |
| P95 matchmaking latency | **2.612 ms** |
| Median latency improvement | **10.1%** |
| P95 latency improvement | **29.6%** |
| Deterministic replay cases passed | **150/150** |
| Selected Java tests passed | **64/64** |
| Infrastructure and security tests passed | **13/13** |
| Diagnostic experiments | 5 |
| Experimental MMR error reduction | **11.2%** |
| Experimental carry-player error reduction | **42.2%** |

> Performance measurements are based on bounded local benchmarks.
> Experimental rating improvements are evaluated separately from the
> frozen server implementation.

---

## ✨ Core Features

### Matchmaking Algorithm

- Adaptive skill-based matchmaking
- Bayesian skill estimation
- Dynamic matchmaking rating (MMR)
- Rating uncertainty tracking
- Competitive 5v5 team balancing
- Dynamic search-window expansion
- Latency-aware player selection
- Party-aware matchmaking
- Party synergy estimation
- Underestimated player detection
- Accelerated player calibration
- Returning-player rating adjustment
- Role-based performance telemetry
- Suspicious performance report detection

### Distributed Backend

- Spring Boot REST APIs
- Automatic matchmaking workers
- Distributed queue processing
- PostgreSQL transactional storage
- Redis queue indexing
- Regional matchmaking partitions
- Queue sharding and worker lanes
- Concurrent ticket reservation
- Database locking and conflict handling
- Worker retry and recovery mechanisms
- Ranked seasons and leaderboards
- Controlled feature rollout

### Reliability and Security

- Role-based service authentication
- Request rate limiting
- Transactional rollback
- Audit logging
- Database migration verification
- Backup and restoration procedures
- Release integrity verification
- SHA-256 checksums
- Operational monitoring dashboard
- Health and readiness checks

### Artificial Intelligence

- Offline reinforcement learning
- Contextual bandit optimization
- Exploration and exploitation
- Persistent learning history
- Bayesian optimization experiments
- Independent evaluation datasets
- Reward and penalty mechanisms
- Regression detection
- Candidate rejection and rollback
- Approval-controlled promotion

---

## 🏗️ System Architecture

```mermaid
flowchart TD

    A[Game Client] --> B[Trusted Game Backend]
    B --> C[Authenticated API Gateway]

    C --> D[Player Admission Service]
    C --> E[Match Result Service]
    C --> F[Ranked Service]

    D --> G[(Redis Queue Index)]
    D --> H[(PostgreSQL)]

    G --> I[Distributed Matchmaking Workers]
    H --> I

    I --> J[Adaptive Matchmaking Engine]

    J --> K[Skill Evaluation]
    J --> L[Party Evaluation]
    J --> M[Latency Evaluation]
    J --> N[Team Optimization]

    K --> O[Match Reservation]
    L --> O
    M --> O
    N --> O

    O --> H

    E --> P[Rating and Calibration Engine]
    P --> H

    F --> H

    Q[Offline AI Optimizer] --> R[Simulation Sandbox]
    R --> S[Independent Evaluation]
    S --> T[Reward and Penalty]
    T --> Q

    S --> U[Candidate Review]
```

### Architecture Components

| Component | Responsibility |
|---|---|
| API Gateway | Authentication, authorization and rate limiting |
| Admission Service | Player registration and queue management |
| Redis | Queue indexing and depth estimation |
| PostgreSQL | Persistent and transactional storage |
| Matchmaking Workers | Automatic match generation |
| Matchmaking Engine | Player selection and team balancing |
| Rating Engine | Skill estimation and rating updates |
| Integrity Service | Suspicious activity evaluation |
| AI Optimizer | Offline parameter optimization |
| Monitoring | Operational health and diagnostics |

---

## 🛠️ Technology Stack

| Category | Technology |
|---|---|
| Programming Languages | Java 21, JavaScript, Python |
| Backend Framework | Spring Boot 3.5.7 |
| Database | PostgreSQL 17 |
| Cache and Queue Index | Redis 7 |
| Runtime | Node.js 24 |
| Build System | Maven |
| Containerization | Docker Compose |
| Testing | JUnit, Node.js Test Runner |
| Machine Learning | LightGBM, Bayesian Optimization |
| Statistical Modeling | Bayesian Estimation, Kalman Filtering |
| Reinforcement Learning | Contextual Bandits |
| Automation | PowerShell |
| Integrity Verification | SHA-256 |

---

## 🧠 Matchmaking Algorithm

The matchmaking engine evaluates multiple factors before creating a match.

| Factor | Purpose |
|---|---|
| Player MMR | Estimate competitive skill |
| Rating uncertainty | Account for incomplete player information |
| Network latency | Prevent unsuitable connections |
| Queue duration | Reduce excessive waiting |
| Party size | Preserve premade groups |
| Party history | Estimate coordination advantages |
| Match history | Improve player calibration |
| Performance telemetry | Evaluate individual contributions |

### 1. Expected Win Probability

The engine uses a logistic probability model.

$$
P(A)=\frac{1}{1+10^{-\frac{\Delta R}{400}}}
$$

Where:

- $P(A)$ is Team A's expected win probability.
- $\Delta R$ is the estimated team rating difference.
- $400$ controls the probability curve.

| Rating Difference | Expected Win Probability |
|---:|---:|
| -400 | 9.09% |
| -200 | 24.03% |
| -100 | 35.99% |
| 0 | 50.00% |
| +100 | 64.01% |
| +200 | 75.97% |
| +400 | 90.91% |

The adaptive implementation additionally accounts for rating uncertainty.

### 2. Rating Uncertainty

Players with limited match history have less reliable ratings.

The engine tracks both estimated skill and uncertainty.

$$
R_i=(\mu_i,\sigma_i)
$$

Where:

- $\mu_i$ represents estimated player skill.
- $\sigma_i$ represents rating uncertainty.

Higher uncertainty permits faster calibration when supported by evidence.

### 3. Dynamic Search Expansion

The matchmaking search window expands with queue duration.

The adaptive search window follows:

$$
W(t)=90+60t+B
$$

Where:

- $t$ represents waiting time in engine units.
- $B$ represents the additional sparse-queue allowance.

This allows the system to gradually relax skill restrictions while
maintaining hard eligibility constraints.

### 4. Competitive Team Optimization

The engine minimizes differences in estimated team strength and uncertainty.

$$
Score=(\Delta Skill)^2+0.0225(\Delta Uncertainty)^2
$$

Lower scores represent better estimated team balance.

For a 5v5 match containing ten solo players, the number of unique team
combinations is:

$$
\frac{\binom{10}{5}}{2}=126
$$

The engine evaluates these unique combinations while eliminating
equivalent mirrored teams.

[View matchmaking implementation](matchmaking/src/main/java/mm/Engine.java)

---

## 📊 Performance Benchmarks

### Final Engine Optimization

The final optimization eliminated redundant member counting during
competitive solo team evaluation.

| Performance Metric | Before | After | Improvement |
|---|---:|---:|---:|
| Median matchmaking latency | 1.5447 ms | **1.3888 ms** | **10.1%** |
| P95 matchmaking latency | 3.7107 ms | **2.6120 ms** | **29.6%** |
| Memory allocation per call | 508,624 B | 508,624 B | Unchanged |
| Median rating calculation | 0.7364 ms | 0.7200 ms | 2.2% lower |
| P95 rating calculation | 1.0165 ms | 1.6091 ms | 58.3% higher |
| Match output hash | 1811896038 | 1811896038 | Identical |

The rating implementation was unchanged during this optimization.
Rating tail latency varied across runs and requires further investigation
under representative workloads.

### Performance Comparison

```mermaid
xychart-beta
    title "Matchmaking Latency Before vs After"
    x-axis ["Before Median", "After Median", "Before P95", "After P95"]
    y-axis "Milliseconds" 0 --> 4
    bar [1.5447, 1.3888, 3.7107, 2.6120]
```

### Individual Benchmark Results

| Benchmark Run | Before | After |
|---|---:|---:|
| Run 1 | 1.5447 ms | 1.4993 ms |
| Run 2 | 1.5349 ms | 1.3888 ms |
| Run 3 | 2.0628 ms | 1.3315 ms |
| **Median** | **1.5447 ms** | **1.3888 ms** |

All three paired runs recorded lower median matchmaking latency.

### Improvement Calculation

$$
Improvement=\frac{Before-After}{Before}\times100
$$

$$
\frac{1.5447-1.3888}{1.5447}\times100=10.1\%
$$

### Computational Work Eliminated

Each 5v5 solo match evaluates 126 unique team combinations.

$$
126\times5\times50=31,500
$$

The optimization eliminates approximately **31,500 redundant member-count
reads** when generating 50 matches from 500 solo players.

### Benchmark Configuration

| Parameter | Configuration |
|---|---|
| Java Version | 21 |
| JVM Compilation | C1 |
| Maximum Heap | 256 MiB |
| Players | 500 |
| Generated Matches | 50 |
| Warmup Iterations | 12 |
| Measured Iterations | 31 |
| Paired Benchmark Runs | 3 |
| Deterministic Replay Cases | 150 |

The benchmark measures the matchmaking engine independently.
Network latency, database execution, Redis operations and player queue
waiting time are excluded.

### Benchmark Evidence

- [Raw performance measurements](matchmaking/checks/profile-paired.csv)
- [Benchmark implementation](matchmaking/checks/ProfileCheck.java)
- [Deterministic replay verification](matchmaking/checks/SplitReplay.java)
- [Performance comparison script](matchmaking/checks/profile.ps1)
- [Complete performance report](matchmaking/REPORT.md)

---

## 📈 Matchmaking Quality Improvements

### Released Algorithm Improvements

The earlier and tuned server policies were evaluated using six independent
simulation seeds with 200 players per seed over 25 simulated days.

| Metric | Earlier Algorithm | Tuned Algorithm | Status |
|---|---:|---:|---|
| Truly balanced matches | 47.03% | **48.52%** | Improved |
| Probability error | 6.570 pp | **6.285 pp** | Improved |
| MMR error | 46.76 | **46.14** | Improved |
| Brier score | 0.24999 | 0.25041 | Slight regression |
| P95 queue wait | 2 ticks | 2 ticks | Unchanged |

**Evaluation seeds:** 8401–8406.

[Previous algorithm data](matchmaking/checks/validation-prior.csv) |
[Improved algorithm data](matchmaking/checks/validation-tuned.csv)

### Final Experimental Algorithm

A separate research experiment evaluated an advanced Bayesian estimator
against the frozen server.

| Metric | Frozen Server | Experimental Algorithm | Improvement |
|---|---:|---:|---:|
| Balanced matches | 49.84% | **54.22%** | +4.38 pp |
| Probability error | 6.159 pp | **5.687 pp** | 7.7% |
| MMR error | 46.14 | **40.99** | 11.2% |
| Underestimated carry-player error | 341.25 | **197.25** | 42.2% |
| Brier score | 0.248948 | **0.248625** | 0.13% |
| Recurring partner bias | +17.58 | +28.26 | Regression |

**Evaluation seeds:** 57000001–57000006.

The final experiment reused these seeds after a correctness fix.
Additional independent evaluation is required.

```mermaid
xychart-beta
    title "Experimental Rating Error Reduction"
    x-axis ["Server MMR Error", "Experimental MMR Error"]
    y-axis "Mean Absolute Error" 0 --> 50
    bar [46.14, 40.99]
```

### Why the Experimental Algorithm Was Retained Separately

The experimental algorithm improved overall rating accuracy but introduced
additional rating bias for recurring party members.

The frozen server retains the existing rating policy until the experimental
algorithm demonstrates stronger fairness and reliability across independent
evaluation datasets.

### Evaluation Evidence

| Dataset | Source |
|---|---|
| Frozen server | [Results CSV](matchmaking/checks/validation-release.csv) |
| Refined estimator | [Results CSV](matchmaking/checks/validation-refined.csv) |
| Posterior estimator | [Results CSV](matchmaking/checks/validation-posterior.csv) |
| Final experimental estimator | [Results CSV](matchmaking/checks/validation-final.csv) |

---

## 🔬 Diagnostic Experiments

Five controlled experiments were conducted to identify the primary
limitations of the matchmaking algorithm.

| Experiment | Balanced Matches | Probability Error | MMR Error |
|---|---:|---:|---:|
| Realistic mixed telemetry | 53.58% | 5.743 pp | 38.50 |
| Clean telemetry | 61.91% | 4.935 pp | 28.61 |
| Exact player skill | **88.42%** | 1.494 pp | 40.18 |
| Exact party synergy | 54.45% | 5.701 pp | 40.08 |
| Combined ideal conditions | **95.49%** | 0.090 pp | 29.40 |

```mermaid
xychart-beta
    title "Balanced Matches Across Diagnostic Experiments"
    x-axis ["Mixed", "Clean", "Exact Skill", "Exact Party", "Ideal"]
    y-axis "Balanced Matches (%)" 0 --> 100
    bar [53.58, 61.91, 88.42, 54.45, 95.49]
```

### Key Findings

- Clean telemetry substantially improves rating estimation.
- Accurate player skill information provides the largest improvement.
- Party synergy estimation alone produces a smaller improvement.
- Exact skill information increased balance by approximately 34.84
  percentage points over the mixed scenario.
- Skill estimation remains the primary research bottleneck.

> Exact-skill experiments use hidden simulation information exclusively
> for diagnostic team selection. These results do not represent production
> matchmaking accuracy.

[Diagnostic results](matchmaking/checks/final-diagnostics.csv) |
[Diagnostic implementation](optimizer/final/diagnostics/run.mjs)

---

## 🎯 Primary Performance Targets

| Metric | Target | Frozen Server | Experimental Result | Status |
|---|---:|---:|---:|---|
| Balanced matches | ≥80% | 49.84% | 54.22% | Research pending |
| Probability error | <3 pp | 6.159 pp | 5.687 pp | Research pending |
| MMR error | <30 | 46.14 | 40.99 | Research pending |
| Matchmaking latency | <5 ms | **1.389 ms** | — | ✅ Achieved |

### Metric Definitions

| Metric | Definition |
|---|---|
| True balance | Percentage of games with hidden win probability between 45% and 55% |
| Probability error | Mean absolute difference between predicted and hidden win probabilities |
| MMR error | Mean absolute difference between learned rating and hidden skill |
| Brier score | Mean squared difference between predicted probability and actual outcome |
| P95 latency | Time below which 95% of measured operations complete |
| Partner bias | Average signed rating error for recurring party members |
| pp | Percentage points |

### Mean Absolute Error

$$
MAE=\frac{1}{n}\sum_{i=1}^{n}\left|Actual_i-Predicted_i\right|
$$

### Brier Score

$$
BS=\frac{1}{N}\sum_{i=1}^{N}(p_i-o_i)^2
$$

Lower values indicate more accurate probability predictions.

---

## 🤖 Artificial Intelligence & Machine Learning

The project includes a separate offline learning environment that evaluates
potential matchmaking improvements through controlled simulation.

### Implemented and Experimental Models

| Model | Purpose |
|---|---|
| Contextual Bandit | Reward-based optimization strategy selection |
| Bayesian Skill Estimation | Player skill inference |
| Bayesian Optimization | Parameter search |
| Gaussian Process | Optimization response estimation |
| LightGBM | Match outcome prediction experiments |
| Kalman Filter | Sequential telemetry estimation experiments |
| Hierarchical Prior | Initial skill estimation experiments |

### Autonomous Learning Cycle

```mermaid
flowchart TD

    A[Observe Simulation State] --> B[Establish Baseline]
    B --> C[Identify Bottleneck]
    C --> D[Select Optimization Strategy]
    D --> E[Execute in Sandbox]
    E --> F[Run Correctness Tests]
    F --> G[Evaluate Performance]
    G --> H{Validation Passed?}

    H -->|Yes| I[Calculate Reward]
    H -->|No| J[Apply Penalty]

    I --> K[Retain Validated Candidate]
    J --> L[Reject Candidate]

    K --> M[Update Learning Policy]
    L --> M

    M --> N[Store Experience]
    N --> A
```

### Optimization Strategy

| Strategy | Description |
|---|---|
| Exploration | Investigate alternative parameter values |
| Exploitation | Prefer previously successful actions |
| Reward | Encourage validated measurable improvements |
| Penalty | Discourage regressions and failed evaluations |
| Persistent memory | Store historical optimization outcomes |
| Validation gates | Reject invalid or unreliable candidates |
| Independent evaluation | Reduce overfitting to development simulations |

The contextual bandit uses a 20% exploration probability and maintains
separate action values for different bottleneck categories.

### Safety Constraints

- The optimizer operates in an isolated evaluation environment.
- Production matchmaking is never automatically modified.
- Correctness and evaluation criteria remain separate from candidate changes.
- Failed candidates cannot replace the validated baseline.
- Production promotion requires explicit approval.

[Optimizer documentation](optimizer/README.md) |
[Machine learning experiments](optimizer/ml/README.md)

---

## 🗄️ Database and Distributed Processing

### PostgreSQL

PostgreSQL provides durable storage for matchmaking operations.

- Player ratings and calibration history
- Queue tickets
- Match reservations
- Match results
- Party history
- Performance telemetry
- Ranked seasons
- Integrity investigations

### Redis

Redis provides an acceleration layer for queue processing.

- Queue indexing
- Queue depth estimation
- Admission coordination
- Queue reconciliation

### Concurrency Management

The matchmaking workers use transactional reservations and PostgreSQL
row-level locking.

```sql
SELECT id, joined, solo_id, ping, rating,
       uncertainty, evidence, calibration_games
FROM queue_tickets
ORDER BY attempted, joined, id
LIMIT 100
FOR UPDATE SKIP LOCKED;
```

This allows concurrent workers to skip tickets already claimed by another
transaction.

### Database Verification

| Verification | Result |
|---|---|
| PostgreSQL connectivity | ✅ Passed |
| Redis connectivity | ✅ Passed |
| Backup creation | ✅ Passed |
| Backup restoration | ✅ Passed |
| Corrupted backup detection | ✅ Passed |
| Legacy schema migration | ✅ Passed |
| Repeat migration | ✅ Passed |
| Queue index verification | ✅ Passed |
| Existing player records preserved | 20/20 |
| Existing game records preserved | 2/2 |
| Observed database deadlocks during profiling | 0 |

[Database schema](matchmaking/src/main/resources/schema.sql) |
[Migration record](matchmaking/FREEZE.md)

---

## 🔐 Security and Reliability

| Security Mechanism | Implementation |
|---|---|
| Service authentication | Independent service credentials |
| Authorization | Role-specific API access |
| Rate limiting | Shared request budgets |
| Input validation | Request and telemetry validation |
| Database consistency | Transactional operations |
| Worker coordination | Row-level locking |
| Audit logging | Structured operational events |
| Artifact integrity | SHA-256 checksums |
| Recovery | Backup and restoration procedures |
| Release management | Verified release packaging |

The trusted game backend is responsible for player authentication,
identity verification and party consent.

Production deployments require appropriate network isolation, encrypted
transport and secure credential management.

---

## 📁 Project Structure

```text
adaptive-matchmaking-engine/
│
├── matchmaking/
│   ├── src/
│   │   ├── main/
│   │   │   ├── java/mm/
│   │   │   │   ├── Engine.java
│   │   │   │   ├── Competitive.java
│   │   │   │   ├── Robust.java
│   │   │   │   ├── Performance.java
│   │   │   │   ├── Season.java
│   │   │   │   └── api/
│   │   │   └── resources/
│   │   └── test/
│   ├── checks/
│   ├── migrations/
│   ├── phase16/
│   ├── compose.yaml
│   ├── pom.xml
│   ├── REPORT.md
│   ├── READINESS.md
│   └── FREEZE.md
│
├── optimizer/
│   ├── engine/
│   ├── diagnostics/
│   ├── ratings/
│   ├── refined/
│   ├── posterior/
│   ├── final/
│   ├── ml/
│   ├── agent.mjs
│   ├── policy.mjs
│   ├── sandbox.mjs
│   └── README.md
│
├── .gitignore
├── .gitattributes
└── README.md
```

---

## 🚀 Installation

### Prerequisites

| Software | Recommended Version |
|---|---|
| Java JDK | 21 |
| Maven | 3.9+ |
| Node.js | 24 |
| PostgreSQL | 17 |
| Redis | 7 |
| Docker | Docker Compose compatible |
| Python | For optional ML experiments |

### 1. Clone the Repository

```bash
git clone https://github.com/cptWOLF01/adaptive-matchmaking-engine.git
```

```bash
cd adaptive-matchmaking-engine
```

### 2. Build the Project

```bash
cd matchmaking
mvn -B -Pphase25 package
```

### 3. Run the Interactive Matchmaking Demo

```bash
java -cp target/classes mm.ConsoleApp
```

The console demonstration runs entirely in memory.

### Manual Testing

| Option | Action |
|---:|---|
| 1 | Add solo player |
| 2 | Add party |
| 3 | Generate simulated players |
| 4 | View queue |
| 5 | Find or display match |
| 6 | Submit match result |
| 7 | View player ratings |
| 8 | View session statistics |

Generate several players, create a match, submit a result and inspect
how individual player ratings change.

---

## 🧪 Testing & Validation

### Run Java Tests

```bash
mvn -B -Pphase25 test
```

### Run Infrastructure and Security Tests

```bash
node --test phase13.test.mjs phase14.test.mjs phase23.test.mjs phase24.test.mjs
```

### Run Short Performance Comparison

```powershell
./checks/profile.ps1
```

This command regenerates the local paired performance measurements.

### Run AI Optimizer Tests

From the repository root:

```bash
cd optimizer
node --test tests.mjs
```

### Run One Optimization Cycle

```bash
node agent.mjs run 1
```

### Create a Verified Release Package

From the matchmaking directory:

```bash
node phase25-release.mjs pack target/local-release
```

```bash
node phase25-release.mjs verify target/local-release
```

Use a fresh output directory for each release package.

### Recorded Test Results

| Test Category | Result |
|---|---:|
| Selected Java tests including backend integration | 64/64 ✅ |
| Infrastructure and gateway tests | 13/13 ✅ |
| Experimental estimator tests | 24/24 ✅ |
| Deterministic replay verification | 150/150 ✅ |
| Authentication smoke test | Passed ✅ |
| Database recovery rehearsal | Passed ✅ |
| Migration verification | Passed ✅ |
| Frozen release file verification | 44/44 ✅ |

These results were recorded across separate local verification passes.
Some test suites overlap. They do not represent continuous integration status.

Database integration tests require isolated PostgreSQL and Redis instances.

[Complete testing and deployment guide](matchmaking/PHASE25.md)

---

## 📚 Research and Inspiration

The project explores concepts from established skill rating and
competitive matchmaking research.

| Research | Application |
|---|---|
| [Microsoft TrueSkill](https://www.microsoft.com/en-us/research/publication/trueskilltm-a-bayesian-skill-rating-system/) | Bayesian skill estimation and uncertainty |
| [Microsoft TrueSkill 2](https://www.microsoft.com/en-us/research/publication/trueskill-2-improved-bayesian-skill-rating-system/) | Individual performance and squad-aware estimation |
| [Glickman Rating Research](https://www.glicko.net/ratings/glicko.pdf) | Rating uncertainty and dynamic skill estimation |

The project contains independent implementations and experimental
adaptations of these concepts.

It does not reproduce proprietary matchmaking systems or claim equivalent
production performance.

---

## 🗺️ Development Roadmap

| Phase | Development Area | Status |
|---|---|---|
| 1–5 | Core matchmaking and backend | ✅ Implemented |
| 6–8 | Competitive matching and distributed processing | ✅ Implemented |
| 9–10 | Performance telemetry and report reliability | ✅ Implemented |
| 11–12 | Player calibration and recovery | ✅ Implemented |
| 13–14 | Distributed services and database sharding | ✅ Implemented |
| 15–17 | Integrity detection and independent review | ✅ Implemented |
| 18–20 | Rollout controls, ranked seasons and party fairness | ✅ Implemented |
| 21–23 | Regional matching, monitoring and recovery | ✅ Implemented |
| 24–25 | Service security and release management | ✅ Implemented |
| Research | Offline AI optimization and diagnostics | ✅ Implemented |
| Optimization | Final bounded bottleneck analysis | ✅ Completed |
| Migration | Local legacy database upgrade | ✅ Completed |
| Staging | Full environment validation | ⏳ Pending |
| Production | Live deployment | ⏳ Pending |

---

## 📄 Documentation

| Document | Description |
|---|---|
| [Technical README](matchmaking/README.md) | Complete backend documentation |
| [Performance Report](matchmaking/REPORT.md) | Algorithm evaluation and calculations |
| [Readiness Audit](matchmaking/READINESS.md) | Deployment verification results |
| [Release Notes](matchmaking/RELEASE.md) | Release changes and measurements |
| [Freeze Record](matchmaking/FREEZE.md) | Final migration and release status |
| [Distributed Architecture](matchmaking/PHASE13.md) | Service architecture |
| [Database Scaling](matchmaking/PHASE14.md) | Database and queue partitioning |
| [Integrity System](matchmaking/PHASE15.md) | Competitive integrity |
| [Independent Review](matchmaking/PHASE17.md) | Label collection and validation |
| [Ranked System](matchmaking/PHASE20.md) | Ranked seasons and rollout controls |
| [Regional Infrastructure](matchmaking/PHASE23.md) | Monitoring and recovery |
| [Deployment Guide](matchmaking/PHASE25.md) | Security, deployment and rollback |
| [AI Optimizer](optimizer/README.md) | Reinforcement learning implementation |
| [ML Experiments](optimizer/ml/README.md) | Machine learning experiments |

---

## ⚠️ Current Limitations

- Real-player telemetry validation is pending.
- Three primary matchmaking quality targets remain unmet.
- Experimental party attribution requires further validation.
- Full staging topology and failover verification are pending.
- Production capacity has not been established for the frozen release.
- Performance results depend on hardware and environment.
- The learning optimizer operates offline.
- Production deployment requires explicit approval.

---

## 📌 Project Status

| Component | Status |
|---|---|
| Core Development | ✅ Complete for Phase 25 |
| Backend Implementation | ✅ Complete |
| AI Optimizer Implementation | ✅ Complete |
| Local Database Migration | ✅ Complete |
| Local Performance Optimization | ✅ Complete |
| Documentation | ✅ Complete |
| Development Freeze | ✅ Active |
| Staging Validation | ⏳ Pending |
| Production Deployment | ⏳ Pending |

---

## 👨‍💻 Author

**cptWOLF01**

[![GitHub](https://img.shields.io/badge/GitHub-cptWOLF01-181717?logo=github)](https://github.com/cptWOLF01)

---

<div align="center">

### Adaptive Matchmaking Engine

**Fairer matches. Smarter ratings. Measurable improvements.**

Built with Java, Spring Boot, PostgreSQL, Redis and Machine Learning.

</div>
