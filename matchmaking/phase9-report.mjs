import {readFileSync,writeFileSync} from 'node:fs';
import assert from 'node:assert/strict';

const read=file=>readFileSync('benchmarks/'+file,'utf8').trim();
const save=(name,body)=>writeFileSync('benchmarks/phase9-'+name+'.md',body+'\n');
const table=(headers,rows)=>[headers,headers.map(()=> '---'),...rows]
  .map(row=>'| '+row.join(' | ')+' |').join('\n')+'\n';
const scenarios=['CLEAN','NOISY','MISSING','INFLATED','MIXED'];
const labels=['ADAPTIVE','COMPETITIVE','PERFORMANCE',...scenarios];

function simulations(){
  let report=`# Phase 9 simulation comparison

PERFORMANCE is Phase 8. CLEAN uses the same contested events with role selection and damped perfect scores. NOISY flips 15% of individual outcomes. MISSING omits 30% of player reports at random. INFLATED assigns perfect scores to a persistent random 5% of players. MIXED combines these faults. Percentages are sampling probabilities. The three roles use the same underlying contest distribution.

The three historical policy columns use earlier information assumptions. PERFORMANCE vs CLEAN isolates the new processing on paired synthetic data. The fault columns measure sensitivity. Seed means receive equal weight. Wait times are simulated seconds. The season checkpoints are cumulative. Recipient bias and drift are signed averages.

After three consecutive valid perfect reports the rating update falls back to the team result until the next valid non-perfect report. The [first run without the streak check](phase9-before-streak.md) used the same seeds and per-game discount. The rule was added after inspecting those runs, so this comparison is exploratory.\n`;
  for (const [suite,seeds,populations] of [['season',20,[100,500]],['replay',50,[60,500]],['validation',100,[60,500]]]){
    const season=suite==='season';
    const lines=read('phase9-'+suite+'.csv').split(/\r?\n/);
    const prior=read('phase8-'+suite+'.csv').split(/\r?\n/);
    assert.deepEqual(lines.filter(line=>!scenarios.includes(line.split(',')[2])),prior);
    const keys=lines.shift().split(',');
    const rows=lines.map(line=>Object.fromEntries(line.split(',').map((v,i)=>[keys[i],v])));
    const total=rows.filter(r=>!season||+r.day===100).reduce((s,r)=>s+Number(r.games),0);
    report+='\n## '+suite+'\n\n'+total+' matches across all policies. Verified '+(prior.length-1)+' historical rows exactly.\n';
    const metrics=season?'trueClosePct predictedClosePct gap oddsErrorPP brier waitP95 pingP95 expired mae drift returnMAE recipientWinPct recipientNetGain recipientBias carrierMAE lateMovement':'trueClosePct gap probabilityErrorPP brier mae10 mae20 p95s unmatched newClosePct newP95s newUnmatched duplicates detected accelerated controlFlags controlBoosts controlMAE20';
    for(const n of populations) for(const day of season?[100,60,20]:[null]){
      const group=rows.filter(r=>+r.population===n&&(!day||+r.day===day));
      const groups=labels.map(p=>group.filter(r=>(r.mode??r.policy)===p));
      for (const g of groups) {
        assert.equal(g.length,seeds);
        for(const key of season?['seed','entries','blocked','rerouted']:['seed'])
          assert.deepEqual(g.map(r=>r[key]),groups[0].map(r=>r[key]));
        if(!season) assert(g.every(r=>+r.duplicates===0));
      }
      report+='\n### '+n+' players'+(day?', day '+day:'')+' ('+seeds+' seeds)\n\n';
      report+=table(['Metric',...labels],metrics.split(' ').map(metric=>[metric,...groups.map(g=>{
        const mean=g.reduce((s,r)=>s+Number(r[metric]),0)/g.length;
        assert(Number.isFinite(mean));
        return mean.toFixed(metric==='brier'?5:2);
      })]));
    }
  }
  save('comparison',report);
}

function load(){
  let report=`# Phase 9 distributed load comparison

Each pair shows the saved baseline followed by Phase 9. Both runs used two local API instances with shared PostgreSQL and Redis. Historical runs were made at different times. Host load and cache state can change. Ramp throughput excludes account creation. Fixed throughput counts players inserted into games within 20 seconds. Queue p95 starts at the server join timestamp. Scheduled p95 includes client scheduling and admission. Dropped requests were never dispatched. Memory is peak sampled MiB. Java and container CPU can exceed 100% across cores. PostgreSQL commit rates include other sessions in the same database.\n`;
  const json=name=>JSON.parse(read(name+'.json'));
  for (const [name,base] of [['ramp','distributed-ramp'],['solo','fixed-solo-final'],['bulk','fixed-bulk-final']]){
    const a=json(base),b=json('phase9-'+name);
    const fixed=name!=='ramp';
    assert.equal(b.instances,2);
    assert.deepEqual(b.results.map(x=>x.players),a.results.map(x=>x.players));
    const pair=(x,y)=>(x??'n/a')+' → '+(y??'n/a');
    const rows=[],resources=[];
    for(const [i,y] of b.results.entries()){
      const x=a.results[i];
      const key=y.rate??y.players;
      assert.equal(y.duplicates+y.failedTicks+(y.invalid??y.invalidTeams),0);
      if(fixed) {
        assert.equal(x.rate,y.rate);
        assert.equal(y.accepted,y.matched+y.remaining);
        assert.equal(y.duration,20);
      } else assert.equal(y.matches*10,y.players);
      const metrics=[r=>r.matchedPerSec??r.matchedPlayersPerSecond,r=>r.waitToInsertMs.p95,
        r=>(r.joinMs??r.join.latencyMs).p95,...(fixed?[r=>r.scheduledToInsertMs.p95,r=>r.dropped,r=>r.accepted,r=>r.remaining]:[r=>r.create.seconds,r=>r.totalSeconds])];
      rows.push([key,...metrics.map(f=>pair(f(x),f(y)))]);
      for(const phase of fixed?['join']:['create','join']) {
        const [u,v]=[a,b].map(d=>d.resources.find(s=>s.players===y.players&&s.phase===phase));
        const fields=['host.avgCpuPct','java.avgCpuPct','java.peakMiB','postgres.avgCpuPct','postgres.peakMiB','redis.avgCpuPct','redis.peakMiB','database.commitsPerSec','database.cacheHitPct','database.peakWaiting','database.deadlocks'];
        resources.push([key+' '+phase,...fields.map(field=>{
          const [section,k]=field.split('.');
          return pair(u[section][k],v[section][k]);
        })]);
      }
    }
    report+='\n## '+name+'\n\n';
    report+=table([fixed?'Target/s':'Players','Matched/s','Queue p95 ms','Join p95 ms',...(fixed?['Scheduled p95 ms','Dropped','Accepted','Tail']:['Create s','Join + drain s'])],rows);
    report+='\n'+table(['Stage','Host CPU %','Java CPU %','Java MiB','PG CPU %','PG MiB','Redis CPU %','Redis MiB','Commits/s','Cache %','Peak blocked','Deadlocks'],resources);
  }
  const cycle=json('phase9-lifecycle');
  report+='\n## Authenticated results across two servers\n\nEach round reuses 1,000 players in 200 parties. Ten percent of player reports are omitted. The harness checks the stored ratings, match records and shared party counts after replaying each submission on the other server.\n\n';
  report+=table(['Round','Games','Successes','Submit p95 ms','Retry p95 ms'],cycle.results.map(r=>[r.round,r.games,r.submit.ok,r.submit.latencyMs.p95,r.retry.latencyMs.p95]));
  save('load-comparison',report);
}
if(!process.argv.includes('--load-only')) simulations();
if(!process.argv.includes('--simulation-only')) load();
