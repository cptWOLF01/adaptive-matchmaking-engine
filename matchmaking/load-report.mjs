// Render the samples from summarize-load.mjs as a portable local report.
import {readFileSync,writeFileSync} from 'node:fs';
const path=process.argv[2].replace(/-summary\.json$/,'');
const {results,resources,concurrency,instances=1}=JSON.parse(readFileSync(path+'-summary.json','utf8'));
const num=n=>n==null?'—':n.toLocaleString('en-US',{maximumFractionDigits:2});
function bar(value,max,unit='') {
  return '<td><div style="--w:'+Math.min(100,value/max*100)+'%">'+num(value)+(value==null?'':unit)+'</div></td>';
}
const stageRows=results.map(s=>`<tr><th>${num(s.players)}</th>
<td>${num(s.matches)}</td><td>${num(s.atEndOfJoins)}</td>
${bar(s.matchedPlayersPerSecond,Math.max(...results.map(r=>r.matchedPlayersPerSecond)))}
${bar(s.waitToInsertMs.p50/1000,5,' s')}${bar(s.waitToInsertMs.p95/1000,5,' s')}
<td>${s.waitToInsertMs.p99/1000} s</td><td>${s.waitToInsertMs.max/1000} s</td><td>${s.totalSeconds} s</td></tr>`).join('');
const resourceRows=resources.map(s=>`<tr><th>${num(s.players)} · ${s.phase}</th>
${bar(s.host.avgCpuPct,100,'%')}${bar(s.java.avgCpuPct,200,'%')}${bar(s.postgres.avgCpuPct,200,'%')}${bar(s.redis.avgCpuPct,200,'%')}
<td>${num(s.java.peakMiB)}</td><td>${num(s.postgres.peakMiB)}</td><td>${num(s.redis.peakMiB)}</td>
<td>${num(s.host.minFreeMiB)}</td></tr>`).join('');
const dbRows=resources.map(({players,phase,database:d})=>`<tr><th>${num(players)} · ${phase}</th>
${bar(d.commitsPerSec,Math.max(...resources.map(s=>s.database.commitsPerSec)))}
<td>${num(d.cacheHitPct)}%</td><td>${num(d.reads)}</td><td>${d.peakActive}</td>
<td>${d.peakWaiting}</td><td>${d.lockWaitSamples} / ${d.samples}</td><td>${d.deadlocks}</td><td>${d.rollbacks}</td></tr>`).join('');
const sum=f=>results.reduce((n,r)=>n+f(r),0);
const baseline=process.argv[3] ? JSON.parse(readFileSync(process.argv[3],'utf8')) : null;
function compare() {
  if (!baseline) return '';
  if (baseline.concurrency !== concurrency) throw Error('Client counts differ');
  const rows=results.map(s=>{
    const old=baseline.results.find(r=>r.players===s.players);
    if (!old) throw Error('Missing baseline stage '+s.players);
    const locks=resources=>resources.find(r=>r.players===s.players && r.phase==='join').database.peakWaiting;
    const delta=(current,previous)=>(current>previous?'+':'')+num((current/previous-1)*100)+'%';
    return `<tr><th>${num(s.players)}</th><td>${num(old.waitToInsertMs.p95)}</td><td>${num(s.waitToInsertMs.p95)}</td>
      <td>${delta(s.waitToInsertMs.p95,old.waitToInsertMs.p95)}</td><td>${num(old.matchedPlayersPerSecond)}</td>
      <td>${num(s.matchedPlayersPerSecond)}</td><td>${delta(s.matchedPlayersPerSecond,old.matchedPlayersPerSecond)}</td>
      <td>${locks(baseline.resources)} → ${locks(resources)}</td></tr>`;
  });
  return `<section><h2>Previous run vs distributed workers</h2><table>
    <thead><tr><th>Players</th><th>Old p95 ms</th><th>New p95 ms</th><th>Wait change</th>
    <th>Old players/s</th><th>New players/s</th><th>Rate change</th><th>Peak blocked</th></tr></thead>
    <tbody>${rows.join('')}</tbody></table><p>Both runs used the same number of HTTP clients on one host.
    Each client waits for a response before its next request, so slower joins can reduce arrivals and queue pressure.
    Peak blocked counts sampled PostgreSQL sessions waiting on locks.</p></section>`;
}
const stats=[['Players',sum(r=>r.players)],['5v5 matches',sum(r=>r.matches)],['Failed requests',sum(r=>r.create.failed+r.join.failed)],['Duplicate assignments',sum(r=>r.duplicates)],['Unmatched',sum(r=>r.remaining)]];
const html=`<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Matchmaking load test</title><style>
*{box-sizing:border-box}body{font:15px/1.55 system-ui;background:#f3f6fa;color:#142b41;margin:0}main{max-width:1200px;margin:auto;padding:3%}
h1{font-size:clamp(28px,4vw,42px);letter-spacing:-.04em;margin:6px 0}h2{font-size:20px;margin:0 0 16px}
small{color:#06675e;letter-spacing:.13em;font-weight:700}p{color:#496178;margin:8px 0 14px}
header{display:flex;flex-wrap:wrap;background:#102f46;color:white;border-radius:12px;padding:15px 0;margin:22px 0}
header div{padding:6px 24px;flex:auto;color:#c5d7e3;font-size:13px}strong{display:block;font-size:26px;color:#85ebd0}
section{margin:16px 0;background:white;border:1px solid #dde5ec;padding:22px;border-radius:12px;overflow:auto;break-inside:avoid}
table{width:100%;font-size:14px;border-collapse:collapse;font-variant-numeric:tabular-nums;white-space:nowrap}
th,td{text-align:right;padding:9px;border-bottom:1px solid #e2ebf1}th:first-child{text-align:left}
thead{font-size:12px;color:#48647c}td div{background:linear-gradient(to right,#d2f3eb var(--w),transparent var(--w));padding:3px 6px;border-radius:3px}
section p{font-size:13px;margin:16px 0 0}@media print{body{background:white}main{padding:0}table{font-size:11px}th,td{padding:4px}*{print-color-adjust:exact}}
</style><main><small>LOCAL BENCHMARK / AUTOMATIC MATCHMAKING</small>
<h1>Queue and database performance</h1><p>${concurrency} concurrent HTTP clients · solo players · 512 MiB maximum Java heap per instance · ${instances} worker processes</p>
<header>${stats.map(([label,value])=>'<div><strong>'+num(value)+'</strong>'+label+'</div>').join('')}</header>
${compare()}
<section><h2>Match formation</h2><table><thead><tr><th>Players</th><th>Matches</th><th>By last join</th><th>Players/s</th><th>p50 wait</th><th>p95 wait</th><th>p99 wait</th><th>Max wait</th><th>Elapsed</th></tr></thead>
<tbody>${stageRows}</tbody></table><p>Wait runs from ticket timestamp to match insert. Elapsed time includes joins and queue drain. Profile creation and result submission are excluded. Wait bars use a five-second scale.</p>
${results.filter(s=>s.batches).map(s=>'<p><b>'+num(s.players)+' players</b> · '+s.batches.full+' of '+s.batches.nonempty+' nonempty batches reached the '+s.batchSize+'-match limit. Longest streak of full batches was '+s.batches.longestFullStreak+'.</p>').join('')}</section>
<section><h2>Worker assignments</h2>${results.map(r=>'<p><b>'+num(r.players)+' players</b> · '+(r.matchesByWorker??[r.matches]).map((count,i)=>'Worker '+(i+1)+' completed '+num(count)+' assignments').join(' · ')+'</p>').join('')}</section>
<section><h2>CPU and memory</h2><p>Java figures combine all test instances.</p><table><thead><tr><th>Phase</th><th>Host CPU</th><th>Java CPU</th><th>PG CPU</th><th>Redis CPU</th><th>Java MiB</th><th>PG MiB</th><th>Redis MiB</th><th>Free MiB</th></tr></thead>
<tbody>${resourceRows}</tbody></table><p>CPU is the sample average. Host CPU spans all logical processors. For Java and containers, 100% is one core. Memory shows sampled peaks for Java working set and containers, and minimum available host memory. Missing readings appear as —. ${resources.some(s=>!s.postgres.samples)?'Docker readings began partway through the first join phase.':''}</p></section>
<section><h2>PostgreSQL activity</h2><table><thead><tr><th>Phase</th><th>Commits/s</th><th>Cache hits</th><th>Blocks read</th><th>Max active</th><th>Max waiting</th><th>Lock samples</th><th>Deadlocks</th><th>Rollbacks</th></tr></thead>
<tbody>${dbRows}</tbody></table><p>Commits, deadlocks and rollbacks cover the shared database. Table and index reads cover the test schema. Active and lock-waiting sessions use the test application name. Lock samples count observations with one or more blocked sessions. Sampling can miss short waits.</p></section>
<p>Runs share a database instance and accumulate prior stages’ rows in an isolated schema. No game results were submitted. The number of players is the stage total.</p></main></html>`;
writeFileSync(path+'.html',html);
