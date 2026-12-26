import {existsSync,readFileSync,writeFileSync} from 'node:fs';

const tuned=process.argv.includes('--tuned');
const split=process.argv.includes('--phase13');
const report=split?'phase13':tuned?'tuned':'scale';
const prefixes=split?[2,4,8,16].map(n=>'phase13-'+n):tuned?['scale-4','tuned-4','scale-8','tuned-8']:['phase12','scale-4','scale-8'];
const labels=split?['2','4','8','16']:tuned?['Old 4','New 4','Old 8','New 8']:['2 · Phase 12','4','8'];
const colors=split?['#4777bc','#00665f','#aa520d','#874479']:tuned?['#91bcb7','#00665f','#deb59a','#a34f19']:['#78879e','#007f79','#a34f19'];
const series=prefixes.map(prefix=>{
  const out={};
  for(const mode of ['bulk','solo','ramp']){
    const file='benchmarks/'+prefix+'-'+mode+'.json';
    if(split&&!existsSync(file)){out[mode]=[];continue;}
    const {results,resources}=JSON.parse(readFileSync(file));
    out[mode]=results.map(r=>{
      const s=resources.find(x=>x.phase==='join'&&x.players===r.players);
      return {size:r.rate??r.players,matched:r.matchedPerSec??r.matchedPlayersPerSecond,
        wait:r.waitToInsertMs.p95,scheduled:r.scheduledToInsertMs?.p95,dropped:r.dropped,
        http:r.joinMs?.p95??r.join.latencyMs.p95,cost:s.postgres.avgCpuPct*s.seconds*10/(r.accepted??r.players),
        cpu:s.host.avgCpuPct,postgres:s.postgres.avgCpuPct,reads:s.database.reads};
    });
  }
  return out;
});
const html=`<!doctype html>
<html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Worker scaling | Matchmaking</title>
<style>
*{box-sizing:border-box}body{margin:0;background:#f4f6f8;color:#163348;font:16px/1.5 system-ui}
main{max-width:1050px;margin:auto;padding:4vw}h1{font-size:clamp(29px,4vw,48px);line-height:1.1;letter-spacing:-.04em;margin:12px 0}
small{letter-spacing:.1em;font-weight:700;color:#356777}p{max-width:78ch}
section{background:white;border:1px solid #dce3e8;border-radius:14px;padding:3%;margin:24px 0}
nav,header{display:flex;gap:14px;flex-wrap:wrap;align-items:center}
select{border:1px solid #adbcc7;border-radius:7px;padding:9px;font:inherit;color:inherit;background:white;max-width:100%}
header{font-size:14px;margin:22px 0}b{border-left:10px solid;padding-left:7px}
table{font-variant-numeric:tabular-nums;width:100%;border-collapse:collapse;text-align:right;font-size:clamp(12px,2vw,15px)}
td,th{border-bottom:1px solid #e6ecf1;padding:9px 3px}
td:nth-child(2){width:44%}i{display:block;margin:3px 0;height:7px;min-width:0;border-radius:0 4px 4px 0}
th:first-child,td:first-child{text-align:left}a{color:#006c77}
</style>
<main><small>MATCHMAKING / DATABASE PERFORMANCE</small><h1>How many workers help?</h1>
<p>${split?'Phase 13 · Two issuers and five JVMs on one machine. Compare the target with matched throughput, skipped arrivals and admission latency.':tuned?'Compare four and eight workers before and after admission tuning. Check skipped arrivals and request latency alongside the matched rate.':'Four workers delivered the highest batched throughput. Eight gave the shortest queue waits at the two highest rates. Both skipped a large share of scheduled arrivals at those rates.'}</p>
<section>
<nav><select id="mode" aria-label="Workload"><option value="bulk">Batched solos</option><option value="solo">One request per player</option><option value="ramp">Population ramp</option></select>
<select id="metric" aria-label="Measurement"><option value="matched">Matched players/s</option><option value="wait">Queue p95 (ms)</option><option value="scheduled">Scheduled to match p95 (ms)</option><option value="dropped">Skipped players</option><option value="cpu">Host CPU (%)</option><option value="postgres">PostgreSQL CPU (%)</option><option value="reads">PostgreSQL block reads</option></select></nav>
<header>${labels.map((label,i)=>'<b style="border-color:'+colors[i]+'">'+label+' workers</b>').join('')}</header>
<table aria-live="polite" id="chart"></table>
<p id="note"></p></section>
<p>CPU samples include queue drain. PostgreSQL CPU can exceed 100% across cores. Bars share one scale per view. A dash means no completed measurement.</p>
<a href="${report}-comparison.md">Full benchmark tables and endurance results</a></main>
<script>
const data=${JSON.stringify(series)};
const mode=document.querySelector('#mode'),metric=document.querySelector('#metric');
metric.add(new Option('HTTP p95 (ms)','http'));
metric.add(new Option('Est. PostgreSQL CPU ms/player','cost'));
function draw(){
 const ramp=mode.value==='ramp';
 for(const o of metric.options)o.disabled=ramp&&['scheduled','dropped'].includes(o.value);
 if(metric.selectedOptions[0].disabled)metric.value='matched';
 const sizes=[...new Set(data.flatMap(s=>s[mode.value].map(x=>x.size)))].sort((a,b)=>a-b);
 const rows=sizes.map(size=>[size,data.map(s=>s[mode.value].find(x=>x.size===size)?.[metric.value])]);
 const max=Math.max(1,...rows.flatMap(r=>r[1]).filter(Number.isFinite));
 const colors=${JSON.stringify(colors)};
 document.querySelector('#chart').innerHTML='<thead><tr><th>'+(ramp?'Players':'Target/s')+'</th><th></th>${labels.map(l=>'<th>'+l+'</th>').join('')}</tr></thead><tbody>'+rows.map(([n,v])=>
 '<tr><td>'+n.toLocaleString('en-US')+'</td><td>'+v.map((x,i)=>'<i style="background:'+colors[i]+';width:'+100*(x??0)/max+'%"></i>').join('')+'</td>'+v.map(x=>'<td>'+(x?.toLocaleString('en-US')??'—')+'</td>').join('')+'</tr>').join('')+'</tbody>';
 document.querySelector('#note').textContent=ramp?'Throughput includes queue drain and excludes player creation.':'20-second windows. Skipped arrivals never reached the API. Queue wait starts at admission. Both latency measures include only players who matched.';
}
mode.onchange=metric.onchange=draw;draw();
</script></html>`;
writeFileSync('benchmarks/'+report+'-chart.html',html);
