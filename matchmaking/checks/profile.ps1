$ErrorActionPreference='Stop'
$root='target/profile-pass'
$csv='checks/profile-paired.csv'
'version,path,medianMs,p95Ms,bytes,meanCpuMs,gc,hash'|Set-Content $csv -Encoding ascii
foreach($label in 'before','after'){
    $sources=Get-ChildItem ../optimizer/engine/*.java|Where-Object Name -ne Engine.java
    $engine=if($label -eq 'before'){'../optimizer/engine/Engine.java'}else{'src/main/java/mm/Engine.java'}
    javac -d "$root/$label" $sources.FullName $engine checks/ProfileCheck.java checks/SplitReplay.java
    if($LASTEXITCODE){throw 'compile failed'}
}
foreach($variant in 'before','after'){
    java -cp "$root/$variant" mm.SplitReplay |Set-Content "$root/$variant.txt" -Encoding ascii
    if($LASTEXITCODE){throw 'replay failed'}
}
if((Get-FileHash "$root/before.txt").Hash -ne (Get-FileHash "$root/after.txt").Hash){throw 'Roster or probability mismatch'}
foreach($label in 'before','after','after','before','before','after'){
    java -Xmx256m -XX:TieredStopAtLevel=1 -cp "$root/$label" mm.ProfileCheck $label|Add-Content $csv -Encoding ascii
    if($LASTEXITCODE){throw 'check failed'}
}
foreach($group in (Import-Csv $csv|Group-Object path)){
    if($group.Count -ne 6 -or ($group.Group.hash|Sort-Object -Unique).Count -ne 1){throw 'Output changed'}
}
Get-Content $csv


