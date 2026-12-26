// Run after summarize-load.mjs. Pass any fixed-rate summary JSON files in display order.
import {readFileSync,writeFileSync} from 'node:fs';
import {basename} from 'node:path';
const files=process.argv.slice(2);
if (!files.length) throw Error('Pass at least one fixed-rate summary file');
const num=x=>x==null?'—':x.toLocaleString('en-US',{maximumFractionDigits:2});
const title={'fixed-baseline':'Individual · original','fixed-solo':'Individual · grouped database writes',
  'fixed-bulk-first':'Gateway · before worker tuning','fixed-bulk-final':'Gateway · tuned workers',
  'fixed-solo-tuned':'Individual · before connection changes','fixed-solo-final':'Individual · final'};
const sections=files.map(file=>{
  const run=JSON.parse(readFileSync(file,'utf8'));
  if(run.mode!=='fixed') throw Error('Expected fixed-rate data');
  const name=basename(file,'.json');
  const rows=run.results.map(r=>{
    const failed=Object.values(r.errors).reduce((a,b)=>a+b,0);
    if(r.dispatched+r.dropped!==r.players || r.accepted+failed!==r.dispatched ||
       r.matched+r.remaining!==r.accepted || r.duplicates || r.invalid || r.failedTicks)
      throw Error('Invalid audit: '+name+' '+r.rate);
    const pct=100*r.byDeadline/r.players;
    return `<tr><th>${num(r.rate)}</th><td>${num(r.dispatched/r.duration)}</td><td>${num(r.admittedPerSec)}</td>
    <td><b>${num(r.matchedPerSec)}</b></td><td><div style="--pct:${pct}%">${num(pct)}%</div></td>
    <td>${num(r.dropped)}</td><td>${num(failed)}</td><td>${num(r.remaining)}</td><td>${num(r.scheduledToInsertMs?.p95)}</td>
    <td>${num(r.peakQueue)}</td><td>${num(r.drainSeconds)}</td></tr>`;
  }).join('');
  const diagnostics=run.results.map(r=>{
    const s=run.resources.find(s=>s.players===r.players&&s.phase==='join');
    return '<tr>'+[r.rate,r.schedulerLagMs?.p95,r.joinMs?.p95,r.waitToInsertMs?.p95,r.peak,s?.host.avgCpuPct,
      s?.java.peakMiB,s?.postgres.avgCpuPct,s?.database.commitsPerSec,s?.database.peakWaiting].map(x=>'<td>'+num(x)+'</td>').join('')+'</tr>';
  }).join('');
  const warm=run.warmup;
  const note=warm ? 'Warm-up only · '+warm.dropped+' unsent and '+(warm.dispatched-warm.accepted)+' failed out of '+warm.players+' scheduled players.'
    : name==='fixed-solo-tuned' ? 'Warm-up only · 612 unsent and 94 connection refusals out of 1,000 scheduled players.' : '';
  return `<section><h2>${title[name]??(run.bulk?'Gateway':'Individual')}</h2><table><thead><tr>
  <th>Target/s</th><th>Sent/s</th><th>Admitted/s</th><th>Matched/s</th><th>On time</th><th>Unsent</th><th>Failed</th>
  <th>Left</th><th>p95 ms</th><th>Peak queue</th><th>Drain s</th></tr></thead><tbody>${rows}</tbody></table>
  <details><summary>Latency and resource samples</summary><p>${note}</p><table><thead><tr>
  <th>Target/s</th><th>Client lag p95 ms</th><th>Join p95 ms</th><th>Queue p95 ms</th><th>Peak in flight</th>
  <th>Host CPU %</th><th>Java MiB</th><th>PG CPU %</th><th>Commits/s</th><th>Max blocked</th>
  </tr></thead><tbody>${diagnostics}</tbody></table></details></section>`;
});
writeFileSync('benchmarks/fixed-rate.html',`<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Fixed-rate matchmaking</title><style>
body{margin:0;background:#edf2f6;color:#163451;font:15px/1.55 system-ui}main{max-width:1240px;margin:auto;padding:3%}
h1{font-size:clamp(24px,4vw,42px);letter-spacing:-.04em;margin:4px 0}h2{font-size:19px;margin:0 0 15px}
section{border-radius:14px;background:white;border:1px solid #dae5ec;overflow:auto;margin:16px 0;padding:20px}
table{width:100%;font-size:14px;font-variant-numeric:tabular-nums;white-space:nowrap;border-collapse:collapse}
th,td{text-align:right;padding:9px;border-bottom:1px solid #e3eaf0}thead,summary{font-size:13px;color:#526780}summary{cursor:pointer;margin-top:13px}
td div{padding:4px 6px;background:linear-gradient(to right,#aff0dc var(--pct),#f2f4f8 var(--pct));border-radius:4px}
p{max-width:95ch;color:#51677a}small{font-weight:700;letter-spacing:.12em;color:#127264}
</style><main><small>LOCAL STRESS TEST / TWO JVMs</small><h1>Fixed-rate matchmaking</h1>
<p>20 seconds per rate · pre-created profiles · 256 outstanding requests maximum. Individual sends one solo player per request.
Gateway schedules 50 requests per second with 10, 20 or 40 independent players each.</p>
<p>Admitted and matched rates count responses and match inserts by the end of the window. On time is the percentage of all scheduled players matched by then.
Unsent slots were skipped by the generator. Left counts players with no complete team after drain. The p95 includes client delay through match insert for matched players.</p>
${sections.join('')}
<p>Queue peak is reconstructed from timestamps for matched tickets. Drain includes polling. Host CPU covers all cores, PostgreSQL CPU uses 100% per core.
Java memory is the combined peak sampled working set. Commits cover the shared database. One machine generated traffic and hosted both workers.</p></main></html>`);
