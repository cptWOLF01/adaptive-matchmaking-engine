$ErrorActionPreference = "Stop"
$files = (Get-ChildItem src/main/java/mm/*.java -File).FullName
javac -d target/phase10 @files
if ($LASTEXITCODE) {throw "Compilation failed"}
$jobs = @(
    @{Name="season"; Args=@("mm.Season","30000","20","--phase10")},
    @{Name="replay"; Args=@("mm.Benchmark","--phase10","10000","50")},
    @{Name="validation"; Args=@("mm.Benchmark","--phase10","20000","100","benchmarks/phase10-cohorts.csv")}
)
$processes = foreach ($job in $jobs) {
    $options = @("-Xmx512m","-XX:ActiveProcessorCount=3","-cp","target/phase10") + $job.Args
    Start-Process -FilePath java -ArgumentList $options -WindowStyle Hidden -PassThru -RedirectStandardOutput "benchmarks/phase10-$($job.Name).csv" -RedirectStandardError "target/phase10-$($job.Name).err"
}
foreach ($process in $processes) { $process.WaitForExit() }
foreach ($process in $processes) {
    if ($process.ExitCode -ne 0) {throw "Simulation failed. Check target/phase10-*.err"}
}
node phase10-report.mjs --simulation-only
if ($LASTEXITCODE) {throw "Historical comparison failed"}

