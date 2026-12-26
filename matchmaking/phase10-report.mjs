import assert from 'node:assert/strict';
import {readFileSync,writeFileSync} from 'node:fs';

const extended=process.argv.includes('--phase12');
const previous=extended?'phase10-':'phase9-';
const current=extended?'phase12-':'phase10-';
const oldLabel=extended?'P10_':'';
const newLabel=extended?'P12_':'P10_';
const version=extended?'11–12':'10';
const baseline=extended?'10':'9';
const read=file=>readFileSync('benchmarks/'+file,'utf8').trim();
const lines=file=>read(file+'.csv').split(/\r?\n/);
const json=file=>JSON.parse(read(file+'.json'));
function parse(input) {
  const keys=input[0].split(',');
  return input.slice(1).map(row=>{
    const values=row.split(',');
    assert.equal(values.length,keys.length);
    return Object.fromEntries(keys.map((k,i)=>[k,values[i]]));
  });
}
const save=(file,report)=>writeFileSync('benchmarks/'+current+file+'.md',report+'\n');
const table=(headers,rows)=>[headers,headers.map(()=> '---'),...rows]
  .map(row=>'| '+row.join(' | ')+' |').join('\n')+'\n';
const scenarios=['CLEAN','NOISY','MISSING','INFLATED','MIXED'];
const pair=(x,y)=>(x??'—')+' → '+(y??'—');
const sum=(g,key)=>g.reduce((s,r)=>s+Number(r[key]),0);

function simulate(){
  let text=`# Phase ${version} rating benchmarks

Each cell shows **Phase ${baseline} → Phase ${version}** on identical seeds. Each seed has equal weight except for the pooled player cohorts. Match outcomes, opponents and individual observations can diverge as the ratings change. Each simulation uses 12 synthetic opportunities per player. Role weights are assumptions. The simulated contest model is the same across roles.

| Feed | Simulated fault |
| --- | --- |
| CLEAN | No added faults |
| NOISY | 15% probability of flipping each contest result |
| MISSING | 30% probability of omitting each player report |
| INFLATED | A persistent random 5% of players report perfect results |
| MIXED | All three faults combined |

True close means a hidden win probability within five percentage points of 50%. Wait times are simulated seconds. Drift and recipient bias are signed. Lower absolute bias is preferable. Season checkpoints are cumulative. Calibration counts are mean players per seed.\n`;
  for (const [suite,count,pops] of [['season',20,[100,500]],['replay',50,[60,500]],['validation',100,[60,500]]]) {
    const season=suite==='season';
    const all=lines(current+suite),hist=lines(previous+suite);
    assert.deepEqual(all.filter(r=>!r.split(',')[2].startsWith(newLabel)),hist);
    const rows=parse(all);
    const final=rows.filter(r=>!season||+r.day===100);
    const label=r=>r.mode??r.policy;
    const total=sum(final,'games');
    const added=sum(final.filter(r=>label(r).startsWith(newLabel)),'games');
    text+='\n## '+suite+'\n\n'+total+' matches including '+added+' Phase '+version+' matches. All '+(hist.length-1)+' historical rows matched exactly.\n';
    const metrics=(season?'trueClosePct predictedClosePct gap oddsErrorPP brier waitP95 pingP95 expired mae drift returnMAE recipientWinPct recipientNetGain recipientBias carrierMAE lateMovement':'trueClosePct gap probabilityErrorPP brier mae10 mae20 p95s unmatched newClosePct newP95s newUnmatched duplicates detected accelerated controlFlags controlBoosts controlMAE20').split(' ');
    for(const n of pops) for(const day of season?[100,60,20]:[0]) {
      const group=rows.filter(r=>+r.population===n&&(!day||+r.day===day));
      const pairs=scenarios.map(s=>{
        const [a,b]=[oldLabel+s,newLabel+s].map(name=>group.filter(r=>label(r)===name));
        assert.equal(a.length,count);
        for (const k of season?['seed','entries','blocked','rerouted']:['seed','controls','underestimated'])
          assert.deepEqual(a.map(r=>r[k]),b.map(r=>r[k]));
        if(!season) assert(b.every(r=>+r.duplicates===0));
        return [a,b];
      });
      text+='\n### '+n+' players'+(day?', day '+day:'')+' ('+count+' seeds)\n\n';
      text+=table(['Metric',...scenarios],metrics.map(metric=>[metric,...pairs.map(groups=>pair(...groups.map(g=>{
        const v=sum(g,metric)/g.length;
        assert(Number.isFinite(v));
        return v.toFixed(metric==='brier'?5:2);
      })))]));
      if(day===100) {
        text+='\nPaired change in true close rate, in percentage points. Intervals use the mean seed difference ± 2.093 standard errors over 20 seeds.\n\n';
        text+=table(['Feed','Mean change','95% interval','Improved seeds'],pairs.map(([a,b],i)=>{
          const delta=b.map((r,j)=>r.trueClosePct-a[j].trueClosePct);
          const mean=delta.reduce((x,y)=>x+y,0)/count;
          const radius=2.093*Math.sqrt(delta.reduce((v,d)=>v+(d-mean)**2,0)/(count*(count-1)));
          return [scenarios[i],mean.toFixed(2),(mean-radius).toFixed(2)+' to '+(mean+radius).toFixed(2),delta.filter(v=>v>0).length];
        }));
      }
    }
  }
  const cohorts=parse(lines(current+'cohorts'));
  text+='\n## Validation after 20 rounds by role\n\nPooled across 100 validation seeds. Inflated reporters overlap the three roles. Their cohort is identified for evaluation only.\n';
  for (const n of [60,500]) {
    const data=[];
    for(const s of scenarios) for(const role of ['DUELIST','SUPPORT','OBJECTIVE','INFLATED_REPORTERS']) {
      if(role==='INFLATED_REPORTERS'&&!['INFLATED','MIXED'].includes(s)) continue;
      const g=[oldLabel+s,newLabel+s].map(p=>cohorts.filter(r=>+r.population===n&&r.policy===p&&r.cohort===role));
      const count=sum(g[0],'count');
      assert(count>0 && count===sum(g[1],'count'));
      data.push([s,role,count,...['absoluteError','signedError'].map(k=>pair(...g.map(rows=>(sum(rows,k)/count).toFixed(2))))]);
    }
    text+='\n### '+n+' players\n\n'+table(['Feed','Cohort','Players','MAE','Bias'],data);
  }
  save('comparison',text);
}

function load(){
  let text=`# Phase ${version} distributed load tests

Each pair shows **Phase ${baseline} → Phase ${version}**. A dash means there was no earlier run at that target. Both runs used two local Java instances sharing PostgreSQL and Redis. These are single runs at different times. CPU, caches and other host workloads may differ. Admission and match reservation exclude rating updates. See the final table for result processing.

Ramp throughput excludes account creation. Fixed stages use 20 seconds per target after a 5-second warmup. Matched/s counts players placed by the deadline. The generator permits 256 pending requests and skips sends more than 100 ms late. Dropped arrivals never reached the API. The accepted total includes late responses. Tail is the accepted remainder below a full match after draining. Queue wait begins at admission. Scheduled latency starts at the planned send time. Both latencies cover matched players only.

Resource rows include drain time. Memory is peak sampled MiB. CPU is an average and may exceed 100% across cores. Database counters can include other sessions on the same database.\n`;
  if(extended) text+='\nThe fixed-rate harness preloads every account before warmup. The extended sweeps used 1,571,000 accounts each, compared with 371,000 in Phase 10. This and different cache conditions limit causal comparisons. The ramp creates accounts stage by stage. P95 values do not cover client-side drops.\n';
  for(const suite of ['ramp','solo','bulk']){
    const old=json(previous+suite),now=json(current+suite);
    const fixed=suite!=='ramp';
    assert.equal(now.instances,2);
    const key=r=>r.rate??r.players;
    assert.deepEqual(now.results.map(key),fixed?[500,1000,2000,5000,10000,...(extended?[15000,20000,25000]:[])]:[25000,50000,100000]);
    const resources=[],rows=[],audit=[],saturation=[];
    for(const r of now.results) {
      const prev=old.results.find(x=>key(x)===key(r));
      assert.equal(r.duplicates+r.failedTicks+(r.invalid??r.invalidTeams),0);
      const failed=fixed?Object.values(r.errors).reduce((x,y)=>x+y,0):r.join.failed;
      if(fixed){
        assert.equal(r.duration,20);
        assert.equal(r.accepted+r.dropped+failed,r.players);
        assert.equal(r.accepted,r.matched+r.remaining);
        assert.equal(r.matched,10*r.matchesByWorker.reduce((x,y)=>x+y,0));
        audit.push([key(r),r.packet,r.players,r.dropped,failed,r.accepted,r.byDeadline,r.matched,r.remaining,r.drainSeconds,r.peakQueue]);
        saturation.push([key(r),r.peak,r.cap,r.schedulerLagMs?.p95,r.admittedPerSec,(100*r.byDeadline/r.players).toFixed(2)+'%']);
      } else assert.equal(r.matches*10,r.players);
      const fields=[x=>x.matchedPerSec??x.matchedPlayersPerSecond,x=>x.waitToInsertMs?.p95,
        x=>(x.joinMs??x.join?.latencyMs)?.p95,...(fixed?[x=>x.scheduledToInsertMs?.p95,x=>x.dropped]:[x=>x.create.seconds,x=>x.totalSeconds])];
      rows.push([key(r),...fields.map(f=>pair(prev&&f(prev),f(r)))]);
      for(const phase of fixed?['join']:['create','join']) {
        const [a,b]=[old,now].map(d=>d.resources.find(s=>s.players===r.players&&s.phase===phase));
        const fields=['host.avgCpuPct','java.avgCpuPct','java.peakMiB','postgres.avgCpuPct','postgres.peakMiB','redis.avgCpuPct','redis.peakMiB','database.commitsPerSec','database.cacheHitPct','database.peakWaiting','database.deadlocks'];
        resources.push([key(r)+' '+phase,...fields.map(field=>{
          const [section,k]=field.split('.');
          return pair(a?.[section][k],b[section][k]);
        })]);
      }
    }
    text+='\n## '+suite+'\n\n';
    text+=table([fixed?'Target/s':'Players','Matched/s','Queue p95 ms','Join p95 ms',...(fixed?['Scheduled p95 ms','Dropped']:['Create s','Join + drain s'])],rows);
    if(fixed) text+='\n'+table(['Target/s','Packet','Scheduled','Dropped','Errors','Accepted','Matched by deadline','Matched after drain (total)','Tail','Drain s','Peak queue'],audit);
    if(fixed && extended) text+='\n'+table(['Target/s','Peak pending','Client cap','Scheduling p95 ms','Admitted/s','Matched by deadline / scheduled'],saturation);
    text+='\n'+table(['Stage','Host CPU %','Java CPU %','Java MiB','PG CPU %','PG MiB','Redis CPU %','Redis MiB','Commits/s','Cache %','Peak blocked','Deadlocks'],resources);
  }
  const old=json(previous+'lifecycle'),now=json(current+'lifecycle');
  text+='\n## Authenticated result processing\n\nEach round reuses 1,000 players in 200 parties. Ten percent of reports are omitted. Each result is retried on the other process. The harness audits persisted match, history, rating and risk records.\n\n';
  text+=table(['Round','Games','Successes','Submit p95 ms','Retry p95 ms'],now.results.map((r,i)=>{
    assert.equal(r.submit.ok+r.retry.ok,200);
    return [r.round,r.games,r.submit.ok,...['submit','retry'].map(k=>pair(old.results[i][k].latencyMs.p95,r[k].latencyMs.p95))];
  }));
  save('load-comparison',text);
}
if(!process.argv.includes('--load-only')) simulate();
if(!process.argv.includes('--simulation-only')) load();

