import assert from 'node:assert/strict';
import {existsSync,readFileSync,writeFileSync} from 'node:fs';
const partial=process.argv.includes('--partial');
const workers=[2,4,8,16];
const name=(w,m)=>'phase13-'+w+'-'+m+'.json';
const read=file=>JSON.parse(readFileSync('benchmarks/'+file,'utf8'));
const matrix=mode=>workers.filter(w=>!partial||existsSync('benchmarks/'+name(w,mode))).map(w=>[w,read(name(w,mode))]);
const baseline=(w,mode)=>[4,8].includes(w)?read('tuned-'+w+'-'+mode+'.json'):null;
const rate=r=>r.matchedPerSec??r.matchedPlayersPerSecond;
const pct=(old,now)=>old?((now/old-1)*100).toFixed(1)+'%':null;
const fmt=v=>typeof v==='number'?v.toLocaleString('en-US',{maximumFractionDigits:2}):v??'—';
const lines=['# Phase 13 distributed service measurements','',
  'The gateway, two admission processes, two worker processes, one results process, PostgreSQL and Redis shared one Windows host. Two independent Node issuers generated fixed-rate traffic. The benchmark used one local/ranked partition and a disposable schema. Worker counts refer to matching threads across both worker processes.','',
  'The previous 4- and 8-worker builds ran two combined API processes and one generator on the same machine at a different time. Results measure the entire configuration. Each point is a single run. The comparison cannot isolate the effect of one code change.',''];
function table(head,rows){
  if(!rows.length)return;
  for(const row of [head,head.map(()=> '---'),...rows])lines.push('| '+row.map(fmt).join(' | ')+' |');
  lines.push('');
}
const summary=[],details=[],database=[],load=[],audit=[],sources=[],issuers=[];
for(const mode of ['solo','bulk','ramp','lifecycle','soak']){
  for(const [w,test] of matrix(mode)){
    sources.push('['+mode+' '+w+']('+name(w,mode)+')');
    const old=baseline(w,mode);
    if(mode==='lifecycle'){
      assert.equal(test.results.length,3);
      for(const r of test.results){
        assert.equal(r.submit.ok,r.games);
        assert.equal(r.retry.ok,r.games);
        details.push([w,r.round,r.games,r.submit.latencyMs.p95,r.retry.latencyMs.p95,r.submit.failed+r.retry.failed]);
      }
      continue;
    }
    if(mode==='soak'){
      const s=test.soak;
      assert(s.seconds>=1800&&test.checks.length===4);
      assert.equal(s.matchesByWorker.length,w);
      assert.equal(s.completedPlayerUpdates,s.completedGames*10);
      assert.equal(s.matchesByWorker.reduce((a,b)=>a+b,0),s.completedGames);
      const after=s.completedGames/s.seconds;
      const prev=old?.soak;
      audit.push([w,s.seconds,s.completedGames,prev?pct(prev.completedGames/prev.seconds,after):null,s.completedPlayerUpdates,s.pacedWaveMs.p95,s.continuousWaveMs.p95,s.failedTicks,s.remaining]);
      for(const s of test.resources)dbRow(mode,w,s.phase,s);
      continue;
    }
    const ramp=mode==='ramp';
    assert.deepEqual(test.results.map(r=>r.rate??r.players),ramp?[25000,50000,100000,250000]:[500,1000,2000,5000,10000,15000,20000,25000,30000,40000,50000]);
    const best=rows=>Math.max(...rows.map(rate));
    const prior=old?best(old.results):null;
    const common=best(test.results.slice(0,ramp?3:8));
    summary.push([mode,w,prior,common,pct(prior,common),best(test.results),rate(test.results.at(-1))]);
    for(const r of test.results){
      const target=r.rate??r.players;
      const admitted=r.accepted??r.join.ok;
      const atEnd=r.matched??(r.matches*10);
      const sum=r.matchesByWorker.reduce((a,b)=>a+b,0);
      assert.equal(r.matchesByWorker.length,w);
      assert.equal(sum*10,atEnd);
      assert.equal(admitted,atEnd+r.remaining);
      assert(r.remaining<10);
      assert.equal(r.duplicates+(r.invalid??r.invalidTeams)+r.failedTicks,0);
      const prev=old?.results.find(x=>(x.rate??x.players)===target);
      if(!ramp){
        assert.equal(r.issuers.length,2);
        assert.notEqual(r.issuers[0].pid,r.issuers[1].pid);
        assert.equal(r.dropped+r.dispatched,r.players);
        assert.equal(r.issuers.reduce((n,g)=>n+g.accepted,0),r.accepted);
        issuers.push([mode,w,target,...r.issuers.map(g=>g.dispatched),...r.issuers.map(g=>g.cpuMs/1000),...r.issuers.map(g=>g.peakKiB/1024)]);
      }
      load.push({mode,row:[w,target,prev?rate(prev):null,rate(r),pct(prev?rate(prev):null,rate(r)),
        ...(ramp?[r.create.seconds,r.join.seconds,r.join.failed]:[r.dropped,r.dispatched,r.dispatched-admitted,r.scheduledToInsertMs.p95]),
        r.waitToInsertMs.p95,admitted,atEnd,r.remaining,r.drainSeconds]});
      const sample=test.resources.find(s=>s.phase==='join'&&s.players===r.players);
      if(sample)dbRow(mode,w,target,sample);
    }
  }
}
function dbRow(mode,w,target,s){
  database.push([mode,w,target,s.host.avgCpuPct,s.java.avgCpuPct,s.java.peakMiB,s.postgres.avgCpuPct,s.postgres.peakMiB,s.redis.avgCpuPct,s.database.reads,s.database.cacheHitPct,s.database.commitsPerSec,s.database.peakWaiting,s.database.deadlocks]);
}
lines.push('[Interactive charts](phase13-chart.html)','','## Coverage','',
  'Only complete runs are included. The archived results predate the final service supervision and readiness changes. A functional check does not establish their performance.','');
table(['Suite','Worker counts completed','Worker counts without a complete run'],
  ['solo','bulk','ramp','lifecycle','soak','recheck'].map(mode=>{
    const counts=mode==='recheck'?[8,16]:workers;
    const done=n=>existsSync('benchmarks/'+name(n,mode));
    return [mode,counts.filter(done).join(', ')||'—',counts.filter(n=>!done(n)).join(', ')||'—'];
  }));
lines.push('## Throughput in players per second','','The common range ends at 25,000 scheduled players/s or 100,000 players. The full range ends at 50,000/s or 250,000 players. Peaks can occur at different targets. Missing baselines are shown as dashes.','');
table(['Workload','Workers','Old peak','Common peak','Change','Full peak','Final stage'],summary);
lines.push('## Interruptions and transport checks','',
  'A clock interruption coincided with an HTTP tail above 25 seconds during the original [four-worker solo run](phase13-4-interrupted.json). The [two-worker](phase13-2-interrupted-bulk.json) and [four-worker](phase13-4-interrupted-bulk.json) bulk attempts failed their audits across host pauses. Those runs are excluded above. The complete replacement sweeps are included.','',
  'The original eight- and sixteen-worker solo sweeps recorded two and five reset requests respectively at 2,000/s. These are counted in the main tables. The gateway was then changed to keep client connections alive longer and expire idle upstream sockets earlier. No failed write was automatically resubmitted. The two-worker bulk process had already started when this change was made.','');
const rechecks=[];
for(const n of [8,16]){
  if(partial&&!existsSync('benchmarks/'+name(n,'recheck')))continue;
  const check=read(name(n,'recheck'));
  sources.push('[recheck '+n+']('+name(n,'recheck')+')');
  for(const r of check.results){
    assert.equal(r.matched+r.remaining,r.accepted);
    rechecks.push([n,r.rate,r.dispatched,r.dispatched-r.accepted,r.dropped,r.matchedPerSec,r.joinMs.p99]);
  }
}
table(['Workers','Target/s','Sent','Unaccepted','Skipped','Matched/s','HTTP p99 ms'],rechecks);
for(const m of ['solo','bulk','ramp']){
  const ramp=m==='ramp';
  lines.push('## '+({solo:'One HTTP request per player',bulk:'Batched admission',ramp:'Population ramp'})[m],'',
    ramp?'Sixteen concurrent clients. Population creation is timed separately. Match throughput includes drain.':'Twenty seconds per stage. Two issuers split packets by sequence number, each allowing 128 in flight. Skipped players missed the deadline, exceeded 100 ms of dispatch lag or encountered a full issuer. Matched/s counts insertions by the deadline. The last counts include drain. Scheduled wait and queue wait cover matched players only. A partial group below ten is cleared after each audit.','');
  table(['Workers',ramp?'Players':'Target/s','Old/s','New/s','Change',...(ramp?['Create s','Join s','Join failures']:['Skipped','Sent','Unaccepted','Scheduled p95 ms']),'Queue p95 ms','Admitted','Matched','Left','Drain s'],load.filter(x=>x.mode===m).map(x=>x.row));
}
lines.push('## Results and same-winner retries','');
table(['Workers','Round','Games','Submit p95 ms','Retry p95 ms','Failures'],details);
lines.push('## Endurance','',audit.length?'The harness checks worker recovery, Redis reconciliation and database reconnect before timing. Each run uses paced 100-player waves for the first third and continuous 400-player waves for the rest.':'No Phase 13 endurance runs completed. Earlier results are excluded.','');
table(['Workers','Seconds','Games','Change in games/s','Player updates','Paced p95 ms','Continuous p95 ms','Failed ticks','Left'],audit);
lines.push('## Resource samples','','Fixed-rate and population join windows include drain. CPU figures are averages. Java covers the five JVMs. Container and process CPU may exceed 100% across cores. Database counters cover the database. Short windows may have sparse samples.','');
table(['Mode','Workers','Stage','Host %','Java %','Java peak MiB','PG %','PG peak MiB','Redis %','PG reads','Hit %','Commits/s','Peak waiting','Deadlocks'],database);
lines.push('## Issuers','','CPU seconds cover send and response processing per stage. Memory is peak resident usage since issuer startup.','');
table(['Mode','Workers','Target/s','Sent A','Sent B','CPU s A','CPU s B','Peak MiB A','Peak MiB B'],issuers);
lines.push('## Raw runs','',sources.join(' · '),'');
writeFileSync('benchmarks/phase13-comparison.md',lines.join('\n'));
console.table(summary);
