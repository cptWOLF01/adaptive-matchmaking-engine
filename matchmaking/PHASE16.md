# Phase 16 — offline integrity validation

The Phase 16 Maven profile builds a standalone command-line tool. Phase 15 remains the server. Replay runs the same observation and assessment code on saved pregame teams and authenticated results. It never starts workers, writes to a database or changes the live review threshold.

## Try the five-game example

Run from the project directory with JDK 21 and Maven in PowerShell.

```powershell
mvn -Pphase16 "-Dtest=IntegrityReplayTest,IntegrityTest" package
java -jar target/engine-phase16.jar phase16/games.jsonl phase16/labels.jsonl | Set-Content target/phase16-report.json -Encoding utf8
if ($LASTEXITCODE) { throw "Replay failed" }
$r = Get-Content target/phase16-report.json -Raw | ConvertFrom-Json
$r.baseline.overall
$r.candidate
$r.comparison.overall
$r.baselineErrors | ConvertTo-Json -Depth 8
```

The example uses deliberately artificial labels. Two tuning players select 64. On three later players, the baseline at 60 produces one correct alert, one false alert and one missed case. At 64 the false alert disappears and the miss remains. This checks arithmetic only. Regenerate the example files with `node phase16/example.mjs`.

## Prepare private data

Use one partition per run because IDs are local to a partition. Export only authorized match data and keep inputs and reports outside source control. The read-only [export query](phase16/export.sql) uses the current PostgreSQL search path. For the default local database, use the following PowerShell command.

```powershell
Get-Content phase16/export.sql -Raw | docker compose exec -T db psql -X -qAt -v ON_ERROR_STOP=1 -U matchmaking -d matchmaking | Set-Content target/games.jsonl -Encoding utf8
if ($LASTEXITCODE) { throw "Export failed" }
```

For a shard, use the corresponding database service and set the search path to its registered schema before the query. Include up to 23 prior telemetry matches per labeled player to warm up the rolling window. The export includes all completed matches with telemetry, including any before Phase 15 was enabled. Limit to the same collection period when comparing to live assessments.

Each UTF-8 JSON line needs game UUID, finishedAt in UTC, teams from the stored match snapshot, winner A or B, and stats keyed by player ID. Use an empty stats object for a valid empty report. The tool rejects duplicate games, out-of-order timestamps, invalid lineups and unknown telemetry players. It holds game IDs for deduplication and up to 24 events per outstanding labeled player.

## Label cases independently

Create a separate labels.jsonl with exactly one row per sampled player. The game identifies the last match available when making the judgment. Include all confirmed kinds or an empty array for verified clean play. Omit uncertain cases. Include unflagged players to measure misses. Escalation alone does not establish misconduct.

```json
{"player":17,"game":"cdaff076-28bb-42b4-be15-716c019b1971","split":"TUNE","expected":["BOOST_PROVIDER"]}
{"player":81,"game":"350831aa-5d67-4838-a853-e16243775f20","split":"HOLDOUT","expected":[]}
```

Valid kinds are SMURF, BOOST_PROVIDER, BOOST_RECIPIENT, DERANKING, WIN_TRADING, BEHAVIOR_CHANGE and REPORT_ANOMALY. The last kind concerns report quality. A positive label means the case warrants review.

All TUNE endpoints must be earlier than every HOLDOUT endpoint. Use different players across splits and keep linked parties separate where possible. Earlier history may appear in both groups. HOLDOUT is mandatory. The tool fails on missing labeled matches or duplicate player labels. Replace both example file paths in the command above with your private paths.

## Interpret the report

* **tuning** contains metrics for thresholds 60 through 100. The candidate maximizes overall F1 on TUNE only. Ties favor fewer false positives, then the lower threshold. Without both positive and clean tuning examples, candidate and comparison are null.
* **baseline** and **comparison** evaluate the current and candidate thresholds on HOLDOUT only. Overall counts measure whether any review was warranted. Each detector is also evaluated separately using its own signal points. A wrong reason can count as a correct overall alert and two detector errors.
* **tp**, **fp**, **tn** and **fn** count true alerts, false alerts, correct negatives and missed cases. Precision measures the confirmed fraction of alerts. Recall measures the detected fraction of positives. False-positive rate measures the flagged fraction of clean cases. F1 is the harmonic mean of precision and recall. Undefined ratios are null.
* **baselineErrors** and **candidateErrors** list missed kinds and unexpected signals with evidence IDs. Review score and player ID refer to the labeled game. The report measures raw signals before any manual dismissals.

Keep the holdout independent. Repeated tuning on the same holdout biases estimates. Check sample sizes and per-kind misses before considering any policy change. No accuracy claim is supported by the bundled fixture.
