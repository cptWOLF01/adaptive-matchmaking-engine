param([switch]$LifecycleOnly)
$ErrorActionPreference = "Stop"
function Invoke-PhaseNineRun([string]$Name,[string[]]$Options) {
    $log = "target/phase9-$Name.log"
    node load-test.mjs --phase9 --distributed --monitor @Options > $log
    if ($LASTEXITCODE) {throw "Failed $Name"}
    $path = (Get-Content $log -First 1).Trim()
    if ($path -notmatch '^target/load_[a-f0-9]{32}\.json$') {throw "Unexpected report path"}
    node summarize-load.mjs $path
    if ($LASTEXITCODE) {throw "Summary failed"}
    Copy-Item -LiteralPath ($path.Replace(".json","-summary.json")) -Destination "benchmarks/phase9-$Name.json"
}
if (!$LifecycleOnly) {
    Invoke-PhaseNineRun "ramp" @("25000","50000","100000")
    Invoke-PhaseNineRun "solo" @("--fixed","500","1000","2000")
    Invoke-PhaseNineRun "bulk" @("--fixed","--bulk","500","1000","2000")
}
Invoke-PhaseNineRun "lifecycle" @("--lifecycle")
