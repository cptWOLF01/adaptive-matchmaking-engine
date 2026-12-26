param([ValidateSet('ramp','lifecycle','solo','bulk','soak','recheck')][string[]]$Suites=@('lifecycle','solo','bulk','ramp'),
      [ValidateSet(2,4,8,16)][int[]]$Workers=@(2,4,8,16),
      [ValidateRange(1800,3600)][int]$Seconds=1800,
      [switch]$Resume)
$ErrorActionPreference='Stop'
$previous=$env:MM_PHASE13,$env:MM_TEST_WORKERS_PER_API,$env:MM_SOAK_SECONDS
try {
    $env:MM_PHASE13='1'
    $env:MM_SOAK_SECONDS=[string]$Seconds
    $rates=@('500','1000','2000','5000','10000','15000','20000','25000','30000','40000','50000')
    foreach ($suite in $Suites) {
        foreach ($n in $Workers) {
            $env:MM_TEST_WORKERS_PER_API=[string]($n/2)
            $prefix="phase13-$n-$suite"
            $output="benchmarks/$prefix.json"
            if ($Resume -and (Test-Path -LiteralPath $output)) {
                $saved=Get-Content -LiteralPath $output -Raw | ConvertFrom-Json
                if ($suite -ne 'soak' -or $saved.soak.seconds -ge $Seconds) {
                    Write-Output "Already completed $prefix"
                    continue
                }
            }
            [string[]]$options=switch ($suite) {
                'ramp' { '25000','50000','100000','250000' }
                'solo' { @('--fixed')+$rates }
                'recheck' { '--fixed','500','1000','2000','5000' }
                'bulk' { @('--fixed','--bulk')+$rates }
                'soak' { '--recovery' }
                'lifecycle' { '--lifecycle' }
            }
            $log="target/$prefix.log"
            Write-Output "$(Get-Date -Format o) starting $prefix"
            node --max-old-space-size=4096 load-test.mjs --phase12 --distributed --monitor @options > $log
            if($LASTEXITCODE){throw "Failure in $prefix"}
            $file=(Get-Content $log -First 1).Trim()
            if($file -notmatch '^target/load_[a-f0-9]{32}\.json$'){throw 'Missing report'}
            node summarize-load.mjs $file > "target/$prefix-metrics.log"
            if($LASTEXITCODE){throw "Summary failed $prefix"}
            Copy-Item -LiteralPath ($file.Replace('.json','-summary.json')) -Destination $output
        }
    }
} finally {
    $env:MM_PHASE13,$env:MM_TEST_WORKERS_PER_API,$env:MM_SOAK_SECONDS=$previous
}
