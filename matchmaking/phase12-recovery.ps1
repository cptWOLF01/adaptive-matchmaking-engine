$ErrorActionPreference = "Stop"
node load-test.mjs --distributed --phase12 --recovery > target/phase12-recovery.log
if ($LASTEXITCODE) {throw "Recovery test failed"}
$path=(Get-Content target/phase12-recovery.log -First 1).Trim()
if ($path -notmatch '^target/load_[a-f0-9]{32}\.json$') {throw "Unexpected recovery report path"}
Copy-Item -LiteralPath $path -Destination benchmarks/phase12-recovery.json
Get-Content benchmarks/phase12-recovery.json -Tail 13
