param([switch]$LifecycleOnly)
$ErrorActionPreference = "Stop"
function Invoke-PhaseTenRun([string]$Name,[string[]]$Options) {
    $log = "target/phase10-$Name.log"
    node load-test.mjs --phase10 --distributed --monitor @Options > $log
    if ($LASTEXITCODE) {throw "Failed $Name"}
    $path = (Get-Content $log -First 1).Trim()
    if ($path -notmatch '^target/load_[a-f0-9]{32}\.json$') {throw "Unexpected report path"}
    node summarize-load.mjs $path
    if ($LASTEXITCODE) {throw "Summary failed"}
    Copy-Item -LiteralPath ($path.Replace(".json","-summary.json")) -Destination "benchmarks/phase10-$Name.json"
}
if (!$LifecycleOnly) {
    Invoke-PhaseTenRun "ramp" @("25000","50000","100000")
    Invoke-PhaseTenRun "solo" @("--fixed","500","1000","2000","5000","10000")
    Invoke-PhaseTenRun "bulk" @("--fixed","--bulk","500","1000","2000","5000","10000")
}
Invoke-PhaseTenRun "lifecycle" @("--lifecycle")

