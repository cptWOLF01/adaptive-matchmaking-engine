import {readFileSync,writeFileSync} from 'node:fs';
import assert from 'node:assert/strict';

const read=name=>readFileSync('benchmarks/'+name,'utf8').trim().replaceAll('\r','');
const json=name=>JSON.parse(read(name+'.json'));
const fmt=n=>n==null?'—':Number(n.toFixed(2)).toLocaleString('en-US');
const lines=['# Database and worker scaling','','Tests used two Spring Boot instances on one host with PostgreSQL and Redis. The historical Phase 12 result used two workers. Both new runs use the optimized code. Comparing four and eight isolates the effect of concurrency more closely. Each test point ran once, so small differences can reflect host load or warm-up.',''];
lines.push('[Explore charts](scale-chart.html)','','## Reading these results','',
  'At the highest batched rate, compare the admission and scheduled-to-match tables alongside throughput. Both configurations reached 256 outstanding requests. Shorter queue waits partly reflect fewer arrivals reaching the server. The single-player path and population ramp exercise different concurrency levels. Avoid extrapolating the batched rates to individual HTTP requests.','',
  '## What changed','','Admission now snapshots solo inputs on the ticket. Workers read whole tickets, look up party members separately and update players by primary key. Automatic reservations bound statement time to ten seconds and favor index lookups locally. Bulk admission takes one of four permits per API before opening a transaction.','',
  'The first [eight-worker run](scale-8-aborted.json) stalled during reservation. A [guarded join](scale-4-aborted.json) and two [JSON](scale-4-unbound.json) [variants](scale-4-bound.json) also timed out. The indexed version passed with [four workers](scale-4-before-pool.json) but [eight exhausted the connection pool](scale-8-pool-exhausted.json). These diagnostic runs are excluded from the tables. Both final configurations use the same admission limit.','');
function table(headers,rows) {
  for(const cells of [headers,headers.map(()=> '---'),...rows])
    lines.push('| '+cells.map(x=>typeof x==='number'?fmt(x):x).join(' | ')+' |');
  lines.push('');
}
const sims=['season','replay','validation','cohorts'].map(name=>{
  const csv=read('scale-'+name+'.csv');
  assert.equal(csv===read('phase12-'+name+'.csv'),true,name+' output changed');
  const [header,...rows]=csv.split('\n').map(x=>x.split(','));
  const games=header.indexOf('games'),day=header.indexOf('day');
  return [name,rows.length,games<0?'—':rows.reduce((n,r)=>n+(day<0||r[day]==='100'?+r[games]:0),0),'Identical'];
});
lines.push('## Seeded simulations','','The shared engine ran once. Season counts use day 100 to avoid double counting. CSV comparisons include all checkpoints, cohorts and policies.','');
table(['Suite','Rows','Games','vs Phase 12'],sims);
console.table(sims);
if(process.argv.includes('--simulation-only')) {
  writeFileSync('target/scale-sim.done','verified');
  process.exit(0);
}
const profile=json('queue-profile');
lines.push('## PostgreSQL queue read','','Temporary tables with 500,000 players and 100,000 queued solos. Seven alternating runs per query, fetching 1,000 tickets each. This isolates read cost and excludes the extra snapshot writes, concurrency and network.','');
table(['Read path','Median ms','Median block accesses'],['original','cached'].map(name=>{
  const median=k=>profile.filter(r=>r.query===name).map(r=>r[k]).sort((a,b)=>a-b)[3];
  return [name,median('ms'),median('blocks')];
}));
const configurations=['phase12','scale-4','scale-8'];
const load=mode=>configurations.map(c=>json(c+'-'+mode));
const gain=(v,b)=>fmt(100*(v/b-1))+'%';
const workers=[2,4,8];
for(const mode of ['bulk','solo','ramp']){
  const runs=load(mode);
  const ramp=mode==='ramp';
  lines.push('## '+({bulk:'Batched solos',solo:'Single-player requests',ramp:'Population ramp'})[mode],'',
    ramp?'Players per second include queue drain. Player creation is timed separately.':'Matched players per second during the 20-second arrival window. Drops are scheduled arrivals the generator skipped. Wait runs from admission to match insertion, including matches during drain.','');
  const details=[],performance=[],resources=[],admission=[];
  for(const [i,base] of runs[0].results.entries()){
    const vals=[],waits=[];
    for(const [j,run] of runs.entries()){
      const r=run.results[i];
      assert.equal(r.players,base.players);
      assert.equal(r.rate,base.rate);
      const matched=ramp?r.matches*10:r.matched;
      if(j){
        assert.equal(r.matchesByWorker.length,workers[j]);
        assert.equal(r.matchesByWorker.reduce((a,b)=>a+b,0)*10,matched);
        assert.equal(matched+r.remaining,ramp?r.players:r.accepted);
        assert(r.remaining>=0 && r.remaining<10);
        assert.equal(r.duplicates+r.failedTicks+(r.invalid??r.invalidTeams),0);
      }
      vals.push(r.matchedPerSec??r.matchedPlayersPerSecond);
      waits.push(r.waitToInsertMs.p95);
      const size=r.rate??r.players;
      if(!ramp) admission.push([size,workers[j],r.peak,r.accepted,r.admittedPerSec,r.joinMs.p95,r.scheduledToInsertMs.p95,r.schedulerLagMs.p95]);
      details.push([size,workers[j],...(ramp?[r.create.seconds,r.join.seconds,r.create.failed+r.join.failed]:[r.dropped,r.dispatched-r.accepted,r.peakQueue]),matched,r.remaining,r.drainSeconds,r.matchesByWorker.join(' / ')]);
      const s=run.resources.find(s=>s.players===r.players&&s.phase==='join');
      if(s) resources.push([size,workers[j],s.host.avgCpuPct,s.java.peakMiB,s.postgres.avgCpuPct,s.postgres.peakMiB,s.redis.avgCpuPct,s.database.reads,s.database.cacheHitPct,s.database.peakWaiting,s.database.deadlocks]);
    }
    performance.push([base.rate??base.players,...vals,gain(vals[1],vals[0]),gain(vals[2],vals[0]),...waits]);
  }
  const label=ramp?'Players':'Target/s';
  table([label,'2/s','4/s','8/s','4 vs 2','8 vs 2','2 p95 ms','4 p95 ms','8 p95 ms'],performance);
  table([label,'Workers',...(ramp?['Create s','Join s','Failed']:['Dropped','Unaccepted','Peak queue']),'Matched','Left','Drain s','Games per worker'],details);
  if(!ramp) {
    lines.push('The generator skips arrivals when 256 requests are outstanding, dispatch is over 100 ms late or the window has closed. Scheduled-to-match latency covers matched players only. A remainder below ten cannot form a game and is cleared between stages.','');
    table([label,'Workers','Peak in flight','Accepted','Admitted/s by deadline','HTTP p95 ms','Scheduled to match p95 ms','Dispatch lag p95 ms'],admission);
  }
  table([label,'Workers','Host CPU %','JVM peak MiB','PG CPU %','PG peak MiB','Redis CPU %','PG reads','Cache %','Peak waiting','Deadlocks'],resources);
}
lines.push('Container CPU can exceed 100% across cores. Join samples include drain. PostgreSQL counters are database-wide. Short stages can have sparse samples.','',
  '## Telemetry and retries','');
table(['Workers','Round','Games','Submit s','Submit p95 ms','Replay p95 ms','Failures'],load('lifecycle').flatMap((run,j)=>run.results.map(r=>[workers[j],r.round,r.games,r.submit.seconds,r.submit.latencyMs.p95,r.retry.latencyMs.p95,r.submit.failed+r.retry.failed])));
if(!process.argv.includes('--peak-only')){
  const endurance=[json('phase12-recovery'),json('scale-4-soak'),json('scale-8-soak')];
  lines.push('## Endurance and recovery','','Each new run passed worker replacement, Redis reconciliation and database reconnect checks before timing. Both ran concurrently in separate schemas and Redis keys on the same machine. Database and host metrics overlap. The first ten minutes used paced 100-player waves like Phase 12. The remaining twenty used continuous 400-player waves. Each wave waits for all games and authenticated results before reusing players. This measures lifecycle stability, with no sustained peak-rate claim.','');
  table(['Workers','Seconds','Paced games','Total games','Player updates','Paced p95 ms','Continuous p95 ms','Failed ticks','Left'],endurance.map(({soak:s},i)=>{
    if(i){assert(s.seconds>=1800);assert.equal(s.matchesByWorker.length,workers[i]);}
    return [workers[i],s.seconds,s.matchedInPaced??s.completedGames,s.completedGames,s.completedPlayerUpdates,s.pacedWaveMs?.p95??'—',s.continuousWaveMs?.p95??'—',s.failedTicks,s.remaining];
  }));
  table(['Workers','Stage','Host CPU %','JVM peak MiB','PG CPU %','PG peak MiB','Redis CPU %','Deadlocks'],endurance.flatMap((r,i)=>(r.resources??[]).filter(s=>['paced','continuous'].includes(s.phase)).map(s=>[workers[i],s.phase,s.host.avgCpuPct,s.java.peakMiB,s.postgres.avgCpuPct,s.postgres.peakMiB,s.redis.avgCpuPct,s.database.deadlocks])));
}
writeFileSync('benchmarks/scale-comparison.md',lines.join('\n')+'\n');
