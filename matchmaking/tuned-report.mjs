import {existsSync,readFileSync,writeFileSync} from 'node:fs';
import assert from 'node:assert/strict';
const read=file=>readFileSync('benchmarks/'+file,'utf8').trim().replaceAll('\r','');
const out=['# Admission and database tuning','','The previous and updated builds used two APIs with either two or four workers per API. The fixed-rate stages ran for 20 seconds after a warm-up. The generator allows 256 outstanding HTTP requests and skips arrivals when saturated, more than 100 ms late or past the deadline. Results are single runs on a shared development machine. The new suite ran individual requests before bulk requests. Background CPU and cache state can differ.',''];
const format=x=>typeof x==='number'?x.toLocaleString('en-US',{maximumFractionDigits:2}):x??'—';
function table(columns,rows){
  for(const row of [columns,columns.map(()=> '---'),...rows]) out.push('| '+row.map(format).join(' | ')+' |');
  out.push('');
}
const simulations=['season','replay','validation','cohorts'].map(name=>{
  const csv=read('tuned-'+name+'.csv');
  assert(csv===read('scale-'+name+'.csv'),name+' changed');
  const [head,...rows]=csv.split('\n').map(line=>line.split(','));
  const day=head.indexOf('day'),games=head.indexOf('games');
  return [name,rows.length,games<0?'—':rows.reduce((n,r)=>n+((day<0||r[day]==='100')?+r[games]:0),0),'Identical'];
});
if(process.argv.includes('--simulation-only')){
  console.table(simulations);
  writeFileSync('target/tuned-sim.verified','verified');
  process.exit(0);
}
const load=(version,n,suite)=>JSON.parse(read(version+'-'+n+'-'+suite+'.json'));
const versions=['scale','tuned'],counts=[4,8],delta=(a,b)=>format((b/a-1)*100)+'%';
const rate=r=>r.matchedPerSec??r.matchedPlayersPerSecond;
const peaks=[];
for(const mode of ['solo','bulk','ramp']){
  const ramp=mode==='ramp';
  out.push('## '+({solo:'One player per request',bulk:'Batched solos',ramp:'Population ramp'})[mode],'',ramp?'Rates include drain and exclude creation.':'Rates count players matched by the deadline. Queue wait starts at admission. The scheduled-to-match metric includes dispatch and admission delay for players who matched.','');
  const comparison=[],admissions=[],resources=[];
  for(const n of counts){
    const runs=versions.map(v=>load(v,n,mode));
    assert.equal(runs[1].results.length,ramp?3:8);
    const [a,b]=runs.map(run=>Math.max(...run.results.map(rate)));
    peaks.push([mode,n,a,b,delta(a,b)]);
    for(const [i,r] of runs[1].results.entries()){
      const prev=runs[0].results[i],size=r.rate??r.players;
      assert.equal(size,prev.rate??prev.players);
      assert.equal(r.matchesByWorker.length,n);
      assert.equal(r.matchesByWorker.reduce((a,b)=>a+b)*10+r.remaining,r.accepted??r.players);
      assert.equal(r.failedTicks+r.duplicates+(r.invalid??r.invalidTeams),0);
      assert(r.remaining<10);
      comparison.push([n,size,rate(prev),rate(r),delta(rate(prev),rate(r)),prev.waitToInsertMs.p95,r.waitToInsertMs.p95,prev.joinMs?.p95??prev.join.latencyMs.p95,r.joinMs?.p95??r.join.latencyMs.p95]);
      admissions.push([n,size,...(ramp?[prev.create.seconds,r.create.seconds,prev.join.seconds,r.join.seconds,r.create.failed+r.join.failed]:[prev.dropped,r.dropped,r.dispatched-r.accepted,prev.scheduledToInsertMs.p95,r.scheduledToInsertMs.p95]),r.remaining,r.drainSeconds]);
      for(const [j,run] of runs.entries()){
        const s=run.resources.find(x=>x.phase==='join'&&x.players===r.players);
        const db=s.database;
        const cpuMs=s.postgres.avgCpuPct*s.seconds*10/(run.results[i].accepted??r.players);
        resources.push([n,size,j?'New':'Old',s.host.avgCpuPct,s.java.peakMiB,s.postgres.avgCpuPct,cpuMs,s.postgres.peakMiB,s.redis.avgCpuPct,db.reads,db.cacheHitPct,db.commitsPerSec,db.peakWaiting,db.deadlocks]);
      }
    }
  }
  const title=ramp?'Players':'Target/s';
  table(['Workers',title,'Old/s','New/s','Change','Old queue p95 ms','New queue p95 ms','Old HTTP p95 ms','New HTTP p95 ms'],comparison);
  table(['Workers',title,...(ramp?['Old create s','New create s','Old join s','New join s','New failures']:['Old skipped','New skipped','New unaccepted','Old scheduled p95 ms','New scheduled p95 ms']),'New left','New drain s'],admissions);
  out.push('### Resources during admission and drain','','CPU is the sample mean. PostgreSQL can use multiple cores. Memory is peak resident usage. PostgreSQL counters cover the database and depend on the amount of admitted work.','');
  table(['Workers',title,'Build','Host %','Java MiB','PG %','Est. PG CPU ms/player','PG MiB','Redis %','PG reads','Hit %','Commits/s','Waiting','Deadlocks'],resources);
}
const rest=out.splice(4);
out.push('## Highest matched rates by workload','');
table(['Workload','Workers','Previous players/s','New players/s','Change'],peaks);
out.push('Peak rows can come from different offered rates. Remaining groups smaller than ten cannot fill a match.','',
  '## Batching trade-off','','The admission query now reuses the player row locked earlier in the same statement. The worker sends transaction settings together. The first pass let small batches collect for 3 ms even under light load. The final version applies that delay only at 16 or more outstanding solo submissions per API. Otherwise a second arrival wakes a waiting writer.','');
if(existsSync('benchmarks/fixed-window/tuned-4-solo.json')){
  const tradeoffs=[];
  for(const n of counts)for(const [label,prefix] of [['Previous','scale'],['Fixed delay','fixed-window/tuned'],['Adaptive','tuned']]){
    const solo=load(prefix,n,'solo').results;
    const ramp=load(prefix,n,'ramp').results.at(-1);
    tradeoffs.push([n,label,Math.max(...solo.map(rate)),rate(ramp),ramp.join.latencyMs.p50]);
  }
  table(['Workers','Build','Peak solo/s','100k population/s','100k HTTP median ms'],tradeoffs);
}
if(existsSync('benchmarks/tuned-check.json')){
  out.push('The standalone check used a fresh process pair, four workers, the standard warm-up and only the 25,000 solo target. The two binaries ran at different times. This is separate from the full rate sweep.','');
  table(['Build','Matched/s','Skipped','HTTP p95 ms','Host CPU %'],['control','check'].map((name,i)=>{
    const run=JSON.parse(read('tuned-'+name+'.json')),r=run.results[0];
    return [i?'New':'Previous',rate(r),r.dropped,r.joinMs.p95,run.resources.at(-1).host.avgCpuPct];
  }));
}
out.push(...rest,'## Result submission and replay','');
const rows=[],soaks=[],memory=[];
for(const n of counts)for(const v of versions){
  const label=v==='scale'?'Old':'New';
  for(const r of load(v,n,'lifecycle').results)
    rows.push([n,label,r.round,r.games,r.submit.latencyMs.p95,r.retry.latencyMs.p95,r.submit.failed+r.retry.failed]);
  if(process.argv.includes('--peak-only'))continue;
  const {soak:s,resources,checks}=load(v,n,'soak');
  assert(s.seconds>=1800&&checks.length===4&&s.matchesByWorker.length===n);
  assert.equal(s.completedPlayerUpdates,s.completedGames*10);
  soaks.push([n,label,s.seconds,s.completedGames,s.completedPlayerUpdates,s.pacedWaveMs.p95,s.continuousWaveMs.p95,s.failedTicks,s.remaining]);
  for(const x of resources)memory.push([n,label,x.phase,x.host.avgCpuPct,x.java.peakMiB,x.postgres.avgCpuPct,x.postgres.peakMiB,x.database.deadlocks]);
}
table(['Workers','Build','Round','Games','Submit p95 ms','Retry p95 ms','Failures'],rows);
if(soaks.length){
  out.push('## Endurance','','Two concurrent 30-minute runs shared the host and database with separate schemas and Redis keys. Recovery checks ran before timing. The first ten minutes used paced waves of 100 players. Continuous 400-player waves followed for twenty minutes. A wave includes admission, matchmaking and authenticated result processing. Host and database metrics overlap.','');
  table(['Workers','Build','Seconds','Games','Updates','Paced p95 ms','Continuous p95 ms','Failed ticks','Left'],soaks);
  table(['Workers','Build','Stage','Host %','Java peak MiB','PG %','PG peak MiB','Deadlocks'],memory);
}
out.push('## Deterministic replay','','One simulation run covers the shared engine. Season game counts use the final day. All intermediate rows are checked.','');
table(['Suite','Rows','Games','Comparison'],simulations);
if(!process.argv.includes('--peak-only')){
  const samples=JSON.parse(read('tuned-admission-profile.json'));
  const median=(a,key)=>a.map(x=>x[key]).sort((a,b)=>a-b)[Math.floor(a.length/2)];
  out.push('## Isolated database checks','','500,000 synthetic players on temporary tables. Admission results use the median of 11 alternating pairs per size after one warm-up pair. The queue read uses seven pairs with 100,000 queued players and a 1,000-ticket window. These omit network time, WAL and concurrent clients. The queue read compares the original lookup with the snapshot path already used in both builds.','');
  table(['Batch','Version','Median ms','Local blocks'],[8,50,128].flatMap(size=>['old','new'].map(v=>{
    const group=samples.filter(x=>x.size===size&&x.version===v&&x.trial>0);
    return [size,v,median(group,'ms'),median(group,'blocks')];
  })));
  const q=JSON.parse(read('tuned-queue-profile.json'));
  table(['Queue read','Median ms','Local blocks'],['original','cached'].map(v=>{
    const group=q.filter(x=>x.query===v);
    return [v,median(group,'ms'),median(group,'blocks')];
  }));
}
writeFileSync('benchmarks/tuned-comparison.md',out.join('\n')+'\n');
