# Phase 17 — independent review and dataset export

This offline workflow uses one partition's chronological [Phase 16 match export](PHASE16.md). It never writes to the live database. A coordinator manages the files and assigns different people to review independently. Reviewer IDs are self-declared. The tool enforces distinct IDs but cannot authenticate people or prevent collusion.

## Prepare a batch

Use JDK 21 and Maven. The example uses five synthetic games from the repository. Use private storage for real exports and review files. Each command requires a fresh output directory.

```powershell
mvn -Pphase17 "-Dtest=ReviewDatasetTest,IntegrityReplayTest,IntegrityTest" package
$jar = "target/engine-phase17.jar"
$games = "phase16/games.jsonl"
java -jar $jar prepare $games 2026-01-05T12:00:00Z 2 3 42 target/batch
```

The arguments after the input are the UTC cutoff, tuning count, holdout count, seed and new directory. Tuning ends strictly before the cutoff. Holdout starts at the cutoff. The sampler chooses distinct player IDs without looking at scores or review status. It uses each player's last game in the selected period. It reserves enough overlapping players for holdout, then samples from remaining eligible players. This can affect representation. Parties and opponents can overlap across splits.

Keep plan.json and the unchanged source export with the coordinator. Give each reviewer a separate copy of **only evidence.jsonl and ballot.jsonl**. Evidence contains the target player, endpoint and up to 24 chronological matches, including other participants' IDs and telemetry. No detector decisions, prior reviews or split assignments are included. Review each ticket using only evidence available by that endpoint. Treat the packet as private.

## Fill the ballots

Edit one JSON object per line in each ballot. Preserve each ticket UUID. Use the same reviewer ID throughout a file, with 1–64 ASCII letters, digits, underscores or hyphens. Give a rationale of 1–500 characters without personal data. Save as UTF-8.

```json
{"ticket":"00000000-0000-4000-8000-000000000001","reviewer":"reviewer01","verdict":"UNSURE","kinds":[],"note":"Too few comparable matches to judge."}
```

* **CLEAN** requires an empty kinds list and affirmative evidence of ordinary play.
* **FLAG** requires every supported kind exactly once. Choose from SMURF, BOOST_PROVIDER, BOOST_RECIPIENT, DERANKING, WIN_TRADING, BEHAVIOR_CHANGE and REPORT_ANOMALY. A feed anomaly does not establish player misconduct.
* **UNSURE** requires an empty kinds list. Use it when evidence is insufficient. Uncertain final judgments are excluded.

## Resolve and export

Collect the completed files separately as target/first.jsonl and target/second.jsonl. Keep the originals.

```powershell
java -jar $jar merge $games target/batch target/first.jsonl target/second.jsonl target/round1
```

The coordinator receives summary.json and audit.jsonl with original votes, rationale and decision source. Agreement requires matching verdicts and identical sets of kinds. Missing, extra or duplicate tickets and reused reviewer IDs fail validation.

**NEEDS_ADJUDICATION** returns exit code 2. Give a third independent reviewer only the new evidence.jsonl and ballot.jsonl from round1. These contain only disagreements. Their decision is final, including UNSURE. Save that completed ballot as target/third.jsonl and run the following command with the original ballots.

```powershell
java -jar $jar merge $games target/batch target/first.jsonl target/second.jsonl target/final target/third.jsonl
```

**NO_HOLDOUT** also returns 2. No usable holdout judgments remain. Prepare another batch. Other errors return a nonzero exit code. Discard incomplete output and retry in a fresh directory.

**VALIDATED** returns 0. Use the successful directory, which may be round1 when reviewers agreed. The tool exports only games required by included players' histories, preserves source order and runs Phase 16 before publishing labels.jsonl. Share only games.jsonl and labels.jsonl with authorized analysts. Keep the audit private. The included report.json contains Phase 16 results. To reproduce with the standalone Phase 16 JAR, run the following command with the successful directory.

```powershell
java -jar target/engine-phase16.jar target/final/games.jsonl target/final/labels.jsonl
```

Validation checks file integrity, reviewer consistency and replay compatibility. It cannot establish ground truth. A tuning set without both positive and clean cases produces no threshold candidate. Examine exclusions, agreement rates and cohort sizes before interpreting metrics.
