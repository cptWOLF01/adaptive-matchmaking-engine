import {spawn, execFileSync} from 'node:child_process';
import {createInterface} from 'node:readline';
import {appendFileSync} from 'node:fs';
import {cpus, freemem} from 'node:os';
import {stripVTControlCharacters} from 'node:util';

const cpu = () => cpus().reduce(([idle,total],c) =>
  [idle+c.times.idle,total+Object.values(c.times).reduce((a,b)=>a+b)], [0,0]);

export function monitor(pids,schema) {
  const file = 'target/'+schema+'.jsonl';
  const children = [];
  let players=0, phase='startup', previous=cpu();
  function record(kind, fields) {
    appendFileSync(file, JSON.stringify({at:Date.now(),players,phase,kind,...fields})+'\n');
  }
  function stream(cmd,args,kind) {
    const child = spawn(cmd,args,{windowsHide:true,stdio:['pipe','pipe','inherit']});
    children.push(child);
    child.stdin.on('error', err => console.warn(kind,err.message));
    createInterface({input:child.stdout}).on('line',line=>{
      line=stripVTControlCharacters(line).trim();
      if (!line) return;
      try {record(kind,JSON.parse(line));}
      catch {console.warn('Invalid sample',kind,line.slice(0,100));}
    });
    return child;
  }
  const containers=execFileSync('docker',['compose','ps','-q','db','redis'],{encoding:'utf8'}).trim().split(/\s+/);
  stream('docker',['stats','--format','{{json .}}',...containers],'container');
  stream('powershell.exe',['-NoProfile','-NonInteractive','-Command',
    '$ErrorActionPreference="Stop"; while ($p=Get-Process -Id '+pids.join(',')+' -ErrorAction SilentlyContinue) {'+
    '[pscustomobject]@{cpuSec=($p | Measure-Object CPU -Sum).Sum;rss=($p | Measure-Object WorkingSet64 -Sum).Sum;ms=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()} | ConvertTo-Json -Compress; Start-Sleep -Seconds 3 }'],'java');
  const db=stream('docker',['compose','exec','-T','db','psql','-X','-qAt','-U','matchmaking'],'pg');
  const query = `select json_build_object(
    'sessions',count(*),'active',count(*) filter(where state='active'),
    'blocked',count(*) filter(where wait_event_type='Lock'),
    'commits',(select xact_commit from pg_stat_database where datname=current_database()),
    'deadlocks',(select deadlocks from pg_stat_database where datname=current_database()),
    'rollbacks',(select xact_rollback from pg_stat_database where datname=current_database()),
    'hits',(select coalesce(sum(heap_blks_hit+coalesce(idx_blks_hit,0)),0) from pg_statio_user_tables where schemaname='${schema}'),
    'reads',(select coalesce(sum(heap_blks_read+coalesce(idx_blks_read,0)),0) from pg_statio_user_tables where schemaname='${schema}'),
    'inserts',(select coalesce(sum(n_tup_ins),0) from pg_stat_user_tables where schemaname='${schema}'),
    'updates',(select coalesce(sum(n_tup_upd),0) from pg_stat_user_tables where schemaname='${schema}'))
    from pg_stat_activity where application_name='${schema}';\n`;
  function sample() {
    const next=cpu();
    record('host',{cpuPct:100*(1-(next[0]-previous[0])/(next[1]-previous[1])),free:freemem()});
    previous=next;
    db.stdin.write(query);
  }
  const timer=setInterval(sample,3000);
  return {
    phase(n,label) {
      players=n;phase=label;
      record('event',{});sample();
      console.log(new Date().toISOString(),players,phase);
    },
    stop() {
      clearInterval(timer);
      db.stdin.end();
      for(const child of children) if(child!==db) child.kill();
    }
  };
}
