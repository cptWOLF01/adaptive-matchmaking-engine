param([string]$Suite='all',[int[]]$Workers=@(4,8))
& "$PSScriptRoot/scale-load.ps1" -Series tuned -Suite $Suite -Workers $Workers
