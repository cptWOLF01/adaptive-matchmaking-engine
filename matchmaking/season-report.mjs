import {readFileSync,writeFileSync} from 'node:fs';
import assert from 'node:assert/strict';

const [head,...lines]=readFileSync('benchmarks/season.csv','utf8').trim().split(/\r?\n/);
const fields=head.split(',');
const rows=lines.map(line=>{
  const values=line.split(',');
  assert.equal(values.length,fields.length);
  const row=Object.fromEntries(fields.map((k,i)=>[k,k==='mode'?values[i]:Number(values[i])]));
  assert(fields.every(k=>k==='mode'||Number.isFinite(row[k])));
  assert.equal(row.entries,10*row.games+row.blocked+row.expired);
  assert(row.pingP95<=100 && row.waitP99<=15);
  return row;
});
const modes=['FIFO','ELO','ADAPTIVE','PARTY','RETURN','EXPERIMENT'];
const seeds=new Set(rows.map(r=>r.seed));
const summary=[];
for(const population of [100,500])for(const day of [20,60,100]){
  const group=rows.filter(r=>r.population===population&&r.day===day);
  for(const seed of seeds){
    const paired=group.filter(r=>r.seed===seed);
    assert.deepEqual(paired.map(r=>r.mode),modes);
    for(const k of ['entries','blocked','rerouted'])assert.equal(new Set(paired.map(r=>r[k])).size,1);
  }
  for(const mode of modes){
    const cohort=group.filter(r=>r.mode===mode);
    const avg=k=>cohort.reduce((sum,r)=>sum+r[k],0)/cohort.length;
    const row={mode,day,population};
    for(const k of fields.slice(4))row[k]=avg(k);
    row.coverage=1000*row.games/row.entries;
    row.blockedPct=100*row.blocked/row.entries;
    row.expiredPct=100*row.expired/row.entries;
    summary.push(row);
  }
}
const matches=rows.filter(r=>r.day===100).reduce((sum,r)=>sum+r.games,0);
const columns=Object.keys(summary[0]);
writeFileSync('benchmarks/season-summary.csv',[columns.join(','),...summary.map(r=>columns.map(k=>
  typeof r[k]==='number'?Number(r[k].toFixed(6)):r[k]).join(','))].join('\n')+'\n');
writeFileSync('benchmarks/season.html',`<!doctype html><html lang="en"><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>Competitive seasons</title>
<style>
*{box-sizing:border-box}body{margin:0;font:15px/1.5 system-ui;background:#f4f6f6;color:#172c40}
main{max-width:1200px;margin:auto;padding:32px 3%}header{background:#112d40;color:#fff;padding:26px;border-radius:16px}
h1{font-size:clamp(26px,4vw,42px);letter-spacing:-.04em;line-height:1.2;margin:10px 0}small{letter-spacing:.1em;color:#84e4c8;font-weight:700}
nav{display:flex;gap:22px;flex-wrap:wrap;margin:20px 0;align-items:center}select{padding:9px;border:1px solid #a9bcc4;border-radius:8px;background:white;color:inherit;font:inherit}
section{background:white;border:1px solid #dae1e4;border-radius:14px;padding:20px 22px;margin:14px 0;overflow:auto}h2{font-size:20px;margin:0 0 10px}table{width:100%;white-space:nowrap;font-variant-numeric:tabular-nums;font-size:14px;border-collapse:collapse}
th,td{padding:9px;text-align:right;border-bottom:1px solid #e0e9e9}th:first-child{text-align:left}thead{color:#4f6679;font-size:13px}tr.live{background:#eff9f6}td div{background:linear-gradient(to right,#9ce2cd var(--w),transparent var(--w));padding:4px 7px;border-radius:4px}p{max-width:100ch;color:#4c6370}a{color:#166754}strong{color:#086b54}
</style><main><header><small>SEASON REPLAY / 5v5</small><h1>Competitive matchmaking</h1>
${matches.toLocaleString('en-US')} simulated matches · ${seeds.size} seeds · 3 regions · 100 days</header>
<nav><label>Population <select id="population"><option>100</option><option selected>500</option></select></label>
<label>Through day <select id="day"><option>20</option><option>60</option><option selected>100</option></select></label>
<a href="season-summary.csv">Summary CSV</a><a href="season.csv">Seed results</a></nav>
<div id="panels"></div>
<section><h2>How to read the season</h2>
<p>The highlighted row is the current adaptive engine. Party and Return change one rule each. Combined applies both. All variants receive the same player arrivals and latency samples.</p>
<p>One recurring duo per 100 players pairs an underrated expert with a lower-skilled recipient through day 60. They play separately afterward. Recipient bias is the signed difference between the recipient’s rating and hidden skill. A value near zero is better.</p>
<p>Returning players take a break on days 31–50. Return error measures the first match after at least 14 days away. Drift is the average change in rating minus the average change in hidden skill. Movement is the average absolute update after day 80.</p></section></main>
<script>
const rows=${JSON.stringify(summary)};
const names=['FIFO','Elo','Adaptive','Party','Return','Combined'];
const population=document.getElementById('population'),day=document.getElementById('day');
function render(){
  const cohort=rows.filter(r=>r.day==day.value&&r.population==population.value);
  function table(title,labels,keys,note){
    const body=cohort.map((r,i)=>{
      const cells=keys.map(k=>{
        const v=r[k];
        if((k==='returnMAE'&&!r.returns)||(k==='lateMovement'&&r.day<=80))return '<td>—</td>';
        const pct=k.endsWith('Pct')||k==='coverage';
        const number=v.toFixed(k==='brier'?4:2)+(pct?'%':'');
        return '<td>'+(k==='trueClosePct'?'<div style="--w:'+v+'%">'+number+'</div>':number)+'</td>';
      }).join('');
      return '<tr class="'+(i===2?'live':'')+'"><th>'+names[i]+'</th>'+cells+'</tr>';
    }).join('');
    return '<section><h2>'+title+'</h2><table><thead><tr><th>Policy</th>'+labels.map(x=>'<th>'+x+'</th>').join('')+'</tr></thead><tbody>'+body+'</tbody></table><p>'+note+'</p></section>';
  }
  document.getElementById('panels').innerHTML=
    table('Match quality',['True balance','Predicted balance','Skill gap','Odds error (pp)','Brier'],['trueClosePct','predictedClosePct','gap','oddsErrorPP','brier'],'Balance counts games with 45–55% win odds. True odds use hidden skills, coordination and latency. Each seed has equal weight.')+
    table('Access and latency',['Matched','Ping blocked','Expired','p95 wait (s)','p95 ping (ms)'],['coverage','blockedPct','expiredPct','waitP95','pingP95'],'Shares use all entries. Percentiles are means of per-seed percentiles for matched players only.')+
    table('Rating stability',['Mean abs. error','Drift','Return error','Movement','Carrier error'],['mae','drift','returnMAE','lateMovement','carrierMAE'],'Errors and changes use rating points. Dashes indicate that the measurement period has not started.')+
    table('Coordinated carry scenario',['Duo games','Duo win rate','Gain per recipient','Recipient bias'],['carryGames','recipientWinPct','recipientNetGain','recipientBias'],'Duo games and win rates count matches played together. Bias tracks recipients through the selected day, including subsequent solo games.');
}
population.onchange=day.onchange=render;render();
</script></html>`);
console.log('Validated',rows.length,'checkpoints and',matches,'matches');

