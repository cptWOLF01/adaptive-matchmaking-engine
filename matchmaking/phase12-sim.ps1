$ErrorActionPreference = "Stop"
$files = (Get-ChildItem src/main/java/mm/*.java -File).FullName
javac -d target/phase12 @files
if ($LASTEXITCODE) {throw "Compilation failed"}
$jobs = @(
    @{Name="season"; Args=@("mm.Season","30000","20","--phase12")},
    @{Name="replay"; Args=@("mm.Benchmark","--phase12","10000","50")},
    @{Name="validation"; Args=@("mm.Benchmark","--phase12","20000","100","benchmarks/phase12-cohorts.csv")}
)
$processes = foreach ($job in $jobs) {
    $options = @("-Xmx512m","-XX:ActiveProcessorCount=3","-cp","target/phase12") + $job.Args
    Start-Process -FilePath java -ArgumentList $options -WindowStyle Hidden -PassThru -RedirectStandardOutput "benchmarks/phase12-$($job.Name).csv" -RedirectStandardError "target/phase12-$($job.Name).err"
}
foreach ($process in $processes) { $process.WaitForExit() }
foreach ($process in $processes) {
    if ($process.ExitCode -ne 0) {throw "Simulation failed. Check target/phase12-*.err"}
}
node phase12-report.mjs --simulation-only
if ($LASTEXITCODE) {throw "Historical comparison failed"}


