import {execFileSync} from 'node:child_process';

// Optional Windows CPU sets for the local lab. Apply to this process only.
// JVMs inherit the coordinator's affinity. Docker remains independently managed.
export function affinity(role) {
  const service=process.env.MM_SERVICE_MASK;
  const issuer=process.env.MM_ISSUER_MASK;
  if(!service&&!issuer)return;
  if(process.platform!=='win32'||![service,issuer].every(s=>/^[1-9][0-9]{0,14}$/.test(s??'')))
    throw Error('Supply two positive Windows affinity masks in decimal');
  if((BigInt(service)&BigInt(issuer))!==0n)throw Error('Service and issuer CPU sets must be disjoint');
  const mask=role==='issuer'?issuer:service;
  const actual=execFileSync('powershell.exe',['-NoProfile','-NonInteractive','-Command',
    `$ErrorActionPreference='Stop'; $p=Get-Process -Id ${process.pid}; $p.ProcessorAffinity=[IntPtr]([long]${mask}); $p.Refresh(); $p.ProcessorAffinity.ToInt64()`],
    {windowsHide:true,encoding:'utf8'}).trim();
  if(actual!==mask)throw Error('Unable to set requested CPU affinity');
  return mask;
}
