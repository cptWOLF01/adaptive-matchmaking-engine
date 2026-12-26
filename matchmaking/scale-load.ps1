param([ValidateSet('bulk','solo','ramp','lifecycle','soak','all')][string]$Suite='all',
      [ValidateSet(4,8)][int[]]$Workers=@(4,8),
      [ValidateSet('scale','tuned')][string]$Series='scale')
$ErrorActionPreference = 'Stop'
function Invoke-ScalingStage([string]$Name,[int]$Count,[string[]]$Options) {
    $env:MM_TEST_WORKERS_PER_API=[string]($Count/2)
    $prefix="$Series-$Count-$Name"
    $log="target/$prefix.log"
    Write-Output "$(Get-Date -Format o) starting $prefix"
    node load-test.mjs --phase12 --distributed --monitor @Options > $log
    if ($LASTEXITCODE) {throw "Failed $prefix"}
    $path=(Get-Content $log -First 1).Trim()
    if ($path -notmatch '^target/load_[a-f0-9]{32}\.json$') {throw 'Unexpected report path'}
    node summarize-load.mjs $path
    if ($LASTEXITCODE) {throw 'Summary failed'}
    Copy-Item -LiteralPath ($path.Replace('.json','-summary.json')) -Destination "benchmarks/$prefix.json"
}
$original=$env:MM_TEST_WORKERS_PER_API
$rates=@('500','1000','2000','5000','10000','15000','20000','25000')
try {
    if ($Suite -eq 'soak') {
        $previous=$env:MM_SOAK_SECONDS
        try {
            $env:MM_SOAK_SECONDS='1800'
            foreach ($count in $Workers) { Invoke-ScalingStage 'soak' $count @('--recovery') }
        } finally { $env:MM_SOAK_SECONDS=$previous }
        return
    }
    $order = if ($Series -eq 'tuned') { 'solo','bulk','ramp','lifecycle' } else { 'bulk','solo','ramp','lifecycle' }
    foreach ($name in $order) {
        if ($Suite -ne 'all' -and $Suite -ne $name) {continue}
        foreach ($count in $Workers) {
            switch ($name) {
                'bulk' { Invoke-ScalingStage $name $count (@('--fixed','--bulk')+$rates) }
                'solo' { Invoke-ScalingStage $name $count (@('--fixed')+$rates) }
                'ramp' { Invoke-ScalingStage $name $count @('25000','50000','100000') }
                'lifecycle' { Invoke-ScalingStage $name $count @('--lifecycle') }
            }
        }
    }
} finally { $env:MM_TEST_WORKERS_PER_API=$original }
