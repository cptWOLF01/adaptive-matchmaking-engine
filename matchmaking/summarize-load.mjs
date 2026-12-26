// node summarize-load.mjs target/load_<id>.json
import {readFileSync,writeFileSync,existsSync} from 'node:fs';
const path=process.argv[2].replace(/\.json$/,'');
const read=file=>readFileSync(file,'utf8').trim().split(/\r?\n/).filter(Boolean).map(line=>JSON.parse(line));
const samples=read(path+'.jsonl');
if (existsSync(path+'-docker.jsonl')) samples.push(...read(path+'-docker.jsonl'));
samples.sort((a,b)=>a.at-b.at);
const events=samples.filter(s=>s.kind==='event');
const summary=[];
const rounded=n=>Number.isFinite(n)?Number(n.toFixed(2)):null;
const mean=a=>rounded(a.reduce((x,y)=>x+y,0)/a.length);
const peak=a=>rounded(Math.max(...a));
const mib=x=>x/1048576;
function container(list) {
  const cpu=list.map(s=>parseFloat(s.CPUPerc)).filter(Number.isFinite);
  const memory=list.map(s=>{
    const match=s.MemUsage?.match(/^([\d.]+)\s*([a-zA-Z]+)/);
    if(!match)return null;
    const [_,n,u]=match;
    return Number(n)*({B:1/1048576,KiB:1/1024,MiB:1,GiB:1024}[u]);
  }).filter(Number.isFinite);
  return {samples:list.length,cpuSamples:cpu.length,memorySamples:memory.length,
    avgCpuPct:mean(cpu),peakCpuPct:peak(cpu),peakMiB:peak(memory)};
}
for(let i=0;i<events.length-1;i++) {
  const {players,at,phase}=events[i];
  if(phase==='audit') continue;
  const end=events[i+1].at;
  const window=samples.filter(s=>s.at>=at && s.at<end);
  const select=kind=>window.filter(s=>s.kind===kind);
  const host=select('host'),java=select('java'),pg=select('pg');
  const delta=key=>pg.at(-1)?.[key]-pg[0]?.[key];
  const javaCpus=java.slice(1).map((s,k)=>100000*(s.cpuSec-java[k].cpuSec)/(s.ms-java[k].ms));
  const service=name=>container(select('container').filter(s=>s.Name.includes('-'+name+'-')));
  summary.push({players,phase,seconds:rounded((end-at)/1000),
    host:{samples:host.length,avgCpuPct:mean(host.map(s=>s.cpuPct)),peakCpuPct:peak(host.map(s=>s.cpuPct)),
      minFreeMiB:rounded(Math.min(...host.map(s=>mib(s.free))))},
    java:{samples:java.length,avgCpuPct:mean(javaCpus),peakCpuPct:peak(javaCpus),peakMiB:peak(java.map(s=>mib(s.rss)))},
    postgres:service('db'),redis:service('redis'),
    database:{samples:pg.length,peakActive:peak(pg.map(s=>s.active)),peakWaiting:peak(pg.map(s=>s.blocked)),
      lockWaitSamples:pg.filter(s=>s.blocked>0).length,
      cacheHitPct:rounded(100*delta('hits')/(delta('hits')+delta('reads'))),
      reads:delta('reads'),hits:delta('hits'),commitsPerSec:rounded(1000*delta('commits')/delta('at')),
      rollbacks:delta('rollbacks'),deadlocks:delta('deadlocks')}});
}
const out={...JSON.parse(readFileSync(path+'.json','utf8')),resources:summary};
if ((out.instances??1)===1 && existsSync(path+'.log')) {
  const batches=[...readFileSync(path+'.log','utf8').matchAll(/Created (\d+) automatic matches/g)];
  let offset=0;
  for(const stage of out.results) {
    let total=0,full=0,streak=0,longest=0;
    const first=offset;
    while(total<stage.matches && offset<batches.length) {
      const count=Number(batches[offset++][1]);
      total+=count;
      if(count===stage.batchSize) { full++;streak++; } else streak=0;
      longest=Math.max(longest,streak);
    }
    if(total!==stage.matches) break;
    stage.batches={nonempty:offset-first,full,longestFullStreak:longest};
  }
}
writeFileSync(path+'-summary.json',JSON.stringify(out,null,2)+'\n');
console.table(summary.map(s=>({n:s.players,phase:s.phase,host:s.host.avgCpuPct,java:s.java.avgCpuPct,
  rss:s.java.peakMiB,pg:s.postgres.avgCpuPct,pgMiB:s.postgres.peakMiB,redis:s.redis.avgCpuPct,
  commits:s.database.commitsPerSec,blocked:s.database.peakWaiting,deadlocks:s.database.deadlocks})));
