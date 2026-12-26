param([switch]$LifecycleOnly)
$ErrorActionPreference = "Stop"
function Invoke-PhaseTwelveRun([string]$Name,[string[]]$Options) {
    $log = "target/phase12-$Name.log"
    node load-test.mjs --phase12 --distributed --monitor @Options > $log
    if ($LASTEXITCODE) {throw "Failed $Name"}
    $path = (Get-Content $log -First 1).Trim()
    if ($path -notmatch '^target/load_[a-f0-9]{32}\.json$') {throw "Unexpected report path"}
    node summarize-load.mjs $path
    if ($LASTEXITCODE) {throw "Summary failed"}
    Copy-Item -LiteralPath ($path.Replace(".json","-summary.json")) -Destination "benchmarks/phase12-$Name.json"
}
if (!$LifecycleOnly) {
    Invoke-PhaseTwelveRun "ramp" @("25000","50000","100000")
    Invoke-PhaseTwelveRun "solo" @("--fixed","500","1000","2000","5000","10000","15000","20000","25000")
    Invoke-PhaseTwelveRun "bulk" @("--fixed","--bulk","500","1000","2000","5000","10000","15000","20000","25000")
}
Invoke-PhaseTwelveRun "lifecycle" @("--lifecycle")


