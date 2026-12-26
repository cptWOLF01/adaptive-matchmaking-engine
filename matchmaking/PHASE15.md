# Phase 15 — competitive integrity

## Local setup

Use JDK 21, Maven and Docker Compose from this directory. These PowerShell commands generate temporary local credentials. Keep the review key away from players and game servers.

```powershell
docker compose up -d --wait
mvn -Pphase15 "-Dbackend=true" package
$env:MM_TELEMETRY_KEY = [guid]::NewGuid().ToString("N")
$env:MM_INTEGRITY_KEY = [guid]::NewGuid().ToString("N")
java -jar target/engine-phase15.jar --spring.profiles.active=phase15
```

For sharded operation, use the same build and credentials. Stop previous servers before upgrading. Use these commands in place of the Java launch above.

```powershell
docker compose --profile phase14 up -d --wait
node phase15-server.mjs plan
node phase15-server.mjs init
node phase15-server.mjs serve
```

The launcher uses phase14.json. Initialization adds tables idempotently to each registered schema. Rerun init after correcting any partial installation. Use the Phase 15 launcher on subsequent starts. Scores and player IDs are local to each region and mode. Prefix API paths with the partition path from plan when using the gateway.

## What counts as evidence

Authenticated PUT requests to `/api/matches/{id}/telemetry?winner=A` or winner B use X-Game-Key. Each committed game adds one observation per participant. Replays do not duplicate history. A failed integrity write rolls back result processing. Existing games are not backfilled.

The rolling window covers 24 games. Missing reports advance the window. Only the selected role metric with 8–100 attempts counts. Expected performance uses pregame ratings against the opposing roster. Each signal lists supporting matches and, for pairs, the related player.

| Signal | Minimum evidence |
| --- | --- |
| Possible smurf | Six usable reports in eight games, five strong wins before 30 games with team odds at most 70%, including three solo wins and three distinct opposing lineups |
| Boost provider or recipient | Four premade wins with strong and weak performances separated by at least 38 percentage points |
| Possible win trading | Four unusual opposing encounters with at least two losses each, or five unusual encounters plus three ordinary performances away from that opponent |
| Possible deranking | Four severe underperforming losses in five games with at least 35% team odds and a 30-point decline from an established same-role baseline |
| Behavior change | Four or more recent comparable reports with a consistent shift averaging at least 32 points from the same-role baseline |
| Report anomaly | Three perfect reports in five games including two losses. Check the feed first |

Both baseline rules require five earlier usable nonperfect reports. Pair rules require three different opposing lineups, qualifying evidence in the last four games and at least 75% qualifying meetings. Strong performance requires 70% to below 96% success and at least 15 points above expectation. Severe underperformance requires at most 15% success and at least 23 points below expectation.

The highest individual signal determines the review score (0–100). Scores of 60 or more open a case. The score is a heuristic priority, with no measured real-world precision. Neither flags nor decisions change ratings, queue access or sanctions. Check game context and data quality before escalating.

## Manual review

In another PowerShell terminal, set MM_INTEGRITY_KEY to the same local review secret. An empty list is normal on a new database. To exercise a case with disposable data, run `mvn -Pphase15 "-Dbackend=true" "-Dtest=IntegrityApiTest" test`. That test creates and removes an isolated schema.

```powershell
$root = "http://127.0.0.1:8091/api/integrity"
$headers = @{"X-Integrity-Key"=$env:MM_INTEGRITY_KEY}
$cases = Invoke-RestMethod "${root}?after=0&limit=25" -Headers $headers
if ($cases.Count) {
    $url = "$root/$($cases[0].playerId)"
    $case = Invoke-RestMethod $url -Headers $headers
    $case.assessment | ConvertTo-Json -Depth 8
    Invoke-RestMethod "$url/reviews" -Headers $headers
}
```

After examining the evidence, submit a decision only for a case you intend to close. Replace the example note with your findings.

```powershell
$body = @{game=$case.latestGame; decision="ESCALATED"; note="Request replay review"} | ConvertTo-Json
Invoke-RestMethod "$url/reviews" -Method Put -Headers $headers -ContentType application/json -Body $body
```

Use DISMISSED or ESCALATED and a nonblank note of up to 500 characters. Identical retries return 204. A stale or conflicting decision returns 409. Refresh the case before acting again. Changed evidence can reopen a case. Use the last player ID as the next after value (limit 1–100). The review endpoint returns the latest 50 decisions with their assessment snapshots. Decision history is retained separately from the rolling window. The shared key does not identify individual reviewers. Keep these endpoints private and use protected transport outside localhost.
