$ErrorActionPreference = "Stop"
$files = (Get-ChildItem src/main/java/mm/*.java -File).FullName
javac -d target/phase9 @files
if ($LASTEXITCODE) {throw "Compilation failed"}
$jobs = @(
    @{Name="season"; Args=@("mm.Season","30000","20","--phase9")},
    @{Name="replay"; Args=@("mm.Benchmark","--phase9","10000","50")},
    @{Name="validation"; Args=@("mm.Benchmark","--phase9","20000","100")}
)
$processes = foreach ($job in $jobs) {
    $options = @("-Xmx512m","-XX:ActiveProcessorCount=3","-cp","target/phase9") + $job.Args
    Start-Process -FilePath java -ArgumentList $options -WindowStyle Hidden -PassThru -RedirectStandardOutput "benchmarks/phase9-$($job.Name).csv" -RedirectStandardError "target/phase9-$($job.Name).err"
}
foreach ($process in $processes) { $process.WaitForExit() }
foreach ($process in $processes) {
    if ($process.ExitCode -ne 0) {throw "Simulation failed. Check target/phase9-*.err"}
}
node phase9-report.mjs --simulation-only
if ($LASTEXITCODE) {throw "Historical comparison failed"}
