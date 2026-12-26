import {readFileSync,writeFileSync} from 'node:fs';
import assert from 'node:assert/strict';

const read=name=>readFileSync('benchmarks/'+name+'.csv','utf8').trim().split(/\r?\n/);
const phase8=process.argv.includes('--phase8');
const prefix=phase8?'phase8-':'competitive-';
let report='# Calibration and party credit comparison\n\nAll original rows reproduced exactly. Each cell averages the per-seed metric. Wait times are simulated seconds. Season checkpoints are cumulative. Delta is competitive minus adaptive.\n';
if(phase8) report='# Phase 8 — individual performance simulation\n\nPerformance adds 12 synthetic contests per player per game with random opponent selection and 75 rating points of match-form noise. This gives the model additional information. These results do not establish the quality of real telemetry. Competitive is the paired no-telemetry control. Delta compares Performance with Competitive. Wait times are simulated seconds. Values are means across seeds. Season checkpoints are cumulative.\n';
for(const suite of ['season','replay','validation']){
  const season=suite==='season';
  const lines=read(prefix+suite);
  const prior=read(phase8?'competitive-'+suite:season?suite:'calibration-'+suite);
  assert.deepEqual(lines.filter(l=>!l.includes(phase8?',PERFORMANCE,':',COMPETITIVE,')),prior);
  const keys=lines.shift().split(',');
  const rows=lines.map(l=>Object.fromEntries(l.split(',').map((v,i)=>[keys[i],v])));
  const policy=r=>r.mode??r.policy;
  const metrics=season?'trueClosePct predictedClosePct gap oddsErrorPP brier waitP95 pingP95 expired mae drift returnMAE recipientWinPct recipientNetGain recipientBias carrierMAE lateMovement':'trueClosePct gap probabilityErrorPP brier mae10 mae20 p95s unmatched newClosePct newP95s newUnmatched duplicates detected accelerated controlFlags controlBoosts controlMAE20';
  const games=rows.filter(r=>!season||r.day==='100').reduce((n,r)=>n+Number(r.games),0);
  report+='\n## '+suite+'\n\n'+games+' matches across all policies. Verified '+(prior.length-1)+' historical rows.\n';
  for(const n of new Set(rows.map(r=>r.population))) for(const day of season?['100','60','20']:[undefined]){
    const group=rows.filter(r=>r.population===n&&r.day===day);
    const [a,b,c]=['ADAPTIVE','COMPETITIVE','PERFORMANCE'].map(p=>group.filter(r=>policy(r)===p));
    assert.deepEqual(b.map(r=>r.seed),a.map(r=>r.seed));
    if(phase8) {
      assert.deepEqual(c.map(r=>r.seed),a.map(r=>r.seed));
      if(season) for(const k of ['entries','blocked','rerouted']) assert.deepEqual(c.map(r=>r[k]),a.map(r=>r[k]));
    }
    assert.equal(a.length,suite==='season'?20:suite==='validation'?100:50);
    report+='\n### '+n+' players'+(day?', day '+day:'')+' ('+a.length+' seeds)\n\n| Metric | Adaptive | Competitive | '+(phase8?'Performance | ':'')+'Delta |\n|---|---:|---:|---:|'+(phase8?'---:|':'')+'\n';
    for(const metric of metrics.split(' ')){
      const [x,y,z]=(phase8?[a,b,c]:[a,b]).map(g=>g.reduce((s,r)=>s+Number(r[metric]),0)/g.length);
      assert(Number.isFinite(x+y+(phase8?z:0)));
      report+='| '+metric+' | '+(phase8?[x,y,z,z-y]:[x,y,y-x]).map(v=>v.toFixed(metric==='brier'?5:2)).join(' | ')+' |\n';
    }
  }
}
writeFileSync('benchmarks/'+prefix+'comparison.md',report);

