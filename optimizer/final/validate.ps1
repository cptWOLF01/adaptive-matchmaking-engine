$ErrorActionPreference='Stop'
foreach($label in 'release','refined','posterior','final'){
$dir=@{release='engine';final='final/engine';posterior='posterior/engine';refined='refined/engine'}[$label]
javac -d "state/verify-$label" "$dir/*.java" final/QualityCheck.java
if($LASTEXITCODE){throw "Compile failed"}
$file="final/validation-$label.csv"
java -Xmx192m -XX:TieredStopAtLevel=1 -cp "state/verify-$label" mm.QualityCheck 57000001 6 MIXED CLEAN |Set-Content $file -Encoding ascii
if($LASTEXITCODE){throw "Evaluation failed"}
Import-Csv $file|Group-Object mode|ForEach-Object {$g=$_.Group;"$label "+$_.Name;foreach($k in 'trueClosePct','oddsErrorPP','mae','carrierMAE','recipientBias','games','brier'){"$k "+($g|Measure-Object $k -Average).Average}}
}


