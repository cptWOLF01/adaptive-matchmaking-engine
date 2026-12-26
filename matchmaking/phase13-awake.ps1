param([Parameter(Mandatory)][scriptblock]$Run)
# Request system availability only for this process while a timed test is
# running. Do not change the power plan or prevent explicit sleep.
$ErrorActionPreference='Stop'
if (-not ('Phase13Availability' -as [type])) {
    Add-Type -TypeDefinition @'
using System.Runtime.InteropServices;
public class Phase13Availability {
    [DllImport("kernel32.dll")]
    public static extern uint SetThreadExecutionState(uint flags);
}
'@
}
if (![Phase13Availability]::SetThreadExecutionState(2147483649)) {throw 'Availability request failed'}
try { & $Run }
finally { [void][Phase13Availability]::SetThreadExecutionState(2147483648) }
