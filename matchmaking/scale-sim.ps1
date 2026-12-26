param([ValidateSet('scale','tuned')][string]$Series='scale')
$ErrorActionPreference = "Stop"
$files = (Get-ChildItem src/main/java/mm/*.java -File).FullName
javac -d "target/$Series" @files
if ($LASTEXITCODE) {throw "Compilation failed"}
$jobs = @(
    @{Name="season"; Args=@("mm.Season","30000","20","--phase12")},
    @{Name="replay"; Args=@("mm.Benchmark","--phase12","10000","50")},
    @{Name="validation"; Args=@("mm.Benchmark","--phase12","20000","100","benchmarks/$Series-cohorts.csv")}
)
$processes = foreach ($job in $jobs) {
    $options = @("-Xmx512m","-XX:ActiveProcessorCount=3","-cp","target/$Series") + $job.Args
    Start-Process -FilePath java -ArgumentList $options -WindowStyle Hidden -PassThru -RedirectStandardOutput "benchmarks/$Series-$($job.Name).csv" -RedirectStandardError "target/$Series-$($job.Name).err"
}
foreach ($process in $processes) { $process.WaitForExit() }
foreach ($process in $processes) {
    if ($process.ExitCode -ne 0) {throw "Simulation failed. Check target/$Series-*.err"}
}
node "$Series-report.mjs" --simulation-only
if ($LASTEXITCODE) {throw "Historical comparison failed"}


