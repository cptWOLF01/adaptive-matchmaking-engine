// Node 22+, run from the project root with the Compose services up.
import { execFileSync, spawn } from 'node:child_process';
import { openSync, closeSync, readFileSync, writeFileSync } from 'node:fs';
import { setTimeout as sleep } from 'node:timers/promises';
import { randomUUID } from 'node:crypto';
import {affinity} from './phase13-affinity.mjs';
import { monitor } from './monitor.mjs';
import { fixedRate } from './fixed-rate.mjs';
import {cluster,gateway,shutdown} from './phase13-services.mjs';
const split=process.env.MM_PHASE13==='1';
if(split)affinity('service');
const gateways=[];
let services;

const phase12=process.argv.includes('--phase12');
const recovery=process.argv.includes('--recovery');
let gates;
const phase10=phase12 || process.argv.includes('--phase10');
const phase9=phase10 || process.argv.includes('--phase9');
const lifecycle=process.argv.includes('--lifecycle');
if (lifecycle && !phase9) throw Error('--lifecycle requires --phase9');
const gameKey=randomUUID();
const fixed=process.argv.includes('--fixed');
const bulk=process.argv.includes('--bulk');
if(bulk&&!fixed)throw Error('--bulk requires --fixed');
const sizes = process.argv.slice(2).filter(arg => !['--recovery','--lifecycle','--phase12','--phase10','--phase9','--original-schedule','--monitor','--distributed','--fixed','--bulk'].includes(arg)).map(Number);
const instances = process.argv.includes('--distributed') ? 2 : 1;
const parallelism=Number(process.env.MM_TEST_WORKERS_PER_API||1);
if(!(split?[1,2,4,8]:[1,2,4]).includes(parallelism)) throw Error('Invalid worker count');
if(split&&instances!==2)throw Error('Phase 13 requires --distributed');
const scale=parallelism>1||split;
if(scale&&!phase12) throw Error('Use --phase12 for the scaling suite');
if(recovery && (!phase12||instances!==2||fixed||lifecycle)) throw Error('Use --phase12 --distributed --recovery');
if (!sizes.length) sizes.push(...(fixed?[500,1000,2000]:[100,1000]));
if (fixed && sizes.some(rate=>rate>(split?50000:25000))) throw Error('Maximum rate exceeded');
if (sizes.some(n => !Number.isSafeInteger(n) || n < 10 || n % 10 || n > (split?250000:100000)))
  throw Error('Pass player counts in multiples of 10 up to 100000');
const schema = 'load_' + randomUUID().replaceAll('-', '');
const report = 'target/' + schema + '.json';
const concurrency = 16;
const originalSchedule = process.argv.includes('--original-schedule');
const results = [];
const servers=[], endpoints=[];
let metrics, requestIndex=0;
function docker(...args) {
  return execFileSync('docker', ['compose','exec','-T', ...args],
    { encoding:'utf8', maxBuffer:(split?320:128)*1024*1024, timeout:120000 }).trim();
}
function sql(query) {
  return docker('db','psql','-X','-qAt','-v','ON_ERROR_STOP=1','-U','matchmaking','-c',query);
}
async function request(path, body, base=endpoints[requestIndex++ % endpoints.length]) {
  const response = await fetch(base + path, {
    method: body === undefined ? 'GET' : 'POST',
    headers: {'Content-Type':'application/json'},
    body: body ? JSON.stringify(body) : undefined,
    signal: AbortSignal.timeout(30000)
  });
  if (!response.ok) throw Error(path + ' HTTP ' + response.status);
  return response.json();
}
async function status() {
  const workers=await Promise.all(endpoints.map(url=>request('/worker',undefined,url)));
  const sum=key=>workers.reduce((n,w)=>n+w[key],0);
  return {...workers[0],ticks:sum('ticks'),matchesCreated:sum('matchesCreated'),
    failedTicks:sum('failedTicks'),counts:workers.flatMap(w=>w.workerCounts??[w.matchesCreated])};
}
async function burst(items, operation) {
  const times = [], errors = {}, values = [];
  let next = 0;
  const start = performance.now();
  async function client() {
    while (next < items.length) {
      const item = items[next++];
      const sent = performance.now();
      try {
        values.push(await operation(item));
        times.push(performance.now() - sent);
      } catch (err) {
        errors[err.message] = (errors[err.message] ?? 0) + 1;
      }
    }
  }
  await Promise.all(Array.from({length:concurrency},client));
  return { values, stats:{ ok:values.length, failed:items.length-values.length, errors,
    seconds:round((performance.now()-start)/1000), latencyMs:percentiles(times) } };
}
const round = n => Number(n.toFixed(2));
function percentiles(times) {
  if (!times.length) return null;
  times.sort((a,b)=>a-b);
  const p = q => round(times[Math.ceil(q * times.length)-1]);
  return {p50:p(.5), p95:p(.95), p99:p(.99), max:p(1)};
}
async function stage(players) {
  metrics?.phase(players,'create');
  const before = await status();
  const created = await burst(Array(players), () => request('/players', null));
  const atStart = await status();
  metrics?.phase(players,'join');
  const start = performance.now();
  const queued = await burst(created.values, p => request('/queue', [{id:p.id, ping:20+p.id%60}]));
  const joined = new Map(queued.values.map(t => [t.members[0].id,t.joinedMillis]));
  let worker = await status();
  const atEndOfJoins = worker.matchesCreated - before.matchesCreated;
  const ticksDuringJoins = worker.ticks - atStart.ticks;
  const endJoins = performance.now();
  console.log({players,joinSeconds:queued.stats.seconds,atEndOfJoins});
  while (worker.matchesCreated - before.matchesCreated < Math.floor(joined.size/10)
         && performance.now() - endJoins < 120000 && worker.failedTicks === before.failedTicks) {
    await sleep(250);
    worker = await status();
  }
  const end = performance.now();
  metrics?.phase(players,'audit');
  // Inspect all committed snapshots, including games outside the API's 50-game history window.
  const data = sql('select (extract(epoch from created_at)*1000)::bigint,snapshot from '+schema+'.games');
  const assigned = new Set(), waits = [];
  let duplicates = 0, invalidTeams = 0, matches = 0;
  for (const row of data.split('\n').filter(Boolean)) {
    const [timestamp, snapshot] = row.split('|');
    const game = JSON.parse(snapshot);
    const teams = [game.a,game.b].map(team=>team.flatMap(p=>p.members.map(m=>m.id)));
    const ids = teams.flat();
    if (!ids.some(id=>joined.has(id))) continue;
    matches++;
    if (teams.some(t=>t.length!==5) || ids.some(id=>!joined.has(id))) invalidTeams++;
    for (const id of ids) {
      if (assigned.has(id)) duplicates++;
      assigned.add(id);
      waits.push(Number(timestamp)-joined.get(id));
    }
  }
  const remaining = Number(sql('select count(*) from '+schema+'.players where ticket is not null'));
  const pendingTickets = Number(sql('select count(*) from '+schema+'.queue_tickets'));
  const redisTickets = Number(docker('redis','redis-cli','zcard',schema));
  const matchesByWorker=worker.counts.map((count,i)=>count-before.counts[i]);
  const result = {players,create:created.stats,join:queued.stats,ticksDuringJoins,atEndOfJoins,matches,
    delayMs:worker.delayMs,batchSize:worker.batchSize, matchesByWorker,pendingTickets,redisTickets,
    drainSeconds:round((end-endJoins)/1000), totalSeconds:round((end-start)/1000),
    matchedPlayersPerSecond:round(assigned.size*1000/(end-start)),waitToInsertMs:percentiles(waits),
    duplicates,invalidTeams,remaining,failedTicks:worker.failedTicks-before.failedTicks};
  results.push(result);
  console.log(JSON.stringify(result));
  writeFileSync(report, JSON.stringify({schema,concurrency,instances,results},null,2)+'\n');
  if (assigned.size !== players || remaining || pendingTickets || redisTickets ||
      worker.matchesCreated-before.matchesCreated!==matches || duplicates || invalidTeams || result.failedTicks ||
      created.stats.failed || queued.stats.failed) throw Error('Stage failed, see '+report);
}
async function launch(i) {
  if(split){
    if(i===2){
      await services.replace();
      endpoints.push(gateways[0].base+'/local/ranked/api');
      return;
    }
    if(!services)services=await cluster({servers,parallelism,schema,gameKey,gates});
    const proxy=await gateway(new Map([['/local/ranked',services.routes[i]]]));
    gateways.push(proxy);
    endpoints.push(proxy.base+'/local/ranked/api');
    return;
  }
  const log = 'target/' + schema + (i?'-'+i:'') + '.log';
  let base;
  const fd = openSync(log,'w');
  const server = spawn('java',['-Xmx512m','-jar',scale?'target/engine-scale.jar':phase12?'target/engine-phase12.jar':phase10?'target/engine-phase10.jar':phase9?'target/engine-phase9.jar':'target/engine-0.1-SNAPSHOT.jar','--server.port=0',
    '--mm.worker.parallelism='+parallelism,
    '--mm.telemetry.calibrated='+phase12,
    '--mm.telemetry.robust='+phase10,
    '--spring.datasource.url=jdbc:postgresql://127.0.0.1:'+(gates?.db.port||process.env.MM_DB_PORT||15432)+'/matchmaking?currentSchema='+schema+'&ApplicationName='+schema,
    ...(gates?['--spring.data.redis.port='+gates.redis.port]:[]),
    '--mm.queue-key='+schema,
    ...(originalSchedule ? ['--mm.worker.delay-ms=1000','--mm.worker.batch-size=10'] : [])
  ], {stdio:['ignore',fd,fd],windowsHide:true,env:{...process.env,MM_TELEMETRY_KEY:phase9?gameKey:''}});
  closeSync(fd);
  servers.push(server);
  for (let i=0;i<180 && server.exitCode===null;i++) {
    const port = readFileSync(log,'utf8').match(/Tomcat started on port (\d+)/)?.[1];
    if (port) { base='http://127.0.0.1:'+port+'/api'; break; }
    await sleep(500);
  }
  if (!base || !(await request('/worker',undefined,base)).enabled) throw Error('Worker unavailable, see '+log);
  endpoints.push(base);
}
console.log(report);
sql('create schema '+schema);
try {
  if(recovery) gates=await (await import('./recovery.mjs')).openGates();
  for(let i=0;i<instances;i++) await launch(i);
  function startMonitor() {
    if (process.argv.includes('--monitor'))
      metrics=monitor(servers.filter(s=>s.exitCode===null&&!s.signalCode).map(s=>s.pid),schema);
    return metrics;
  }
  if (!recovery) startMonitor();
  if(recovery) {
    const {exercise}=await import('./recovery.mjs');
    await exercise({servers,endpoints,launch,gates,request,gameKey,sql,schema,docker,startMonitor,scale,
      save:data=>writeFileSync(report,JSON.stringify({schema,instances,...data},null,2))});
  } else if(lifecycle) {
    const {runLifecycle}=await import('./telemetry-load.mjs');
    const rounds=await runLifecycle({endpoints,gameKey,burst,request,sql,schema,status,metrics,phase10});
    writeFileSync(report,JSON.stringify({schema,instances,mode:'telemetry',results:rounds},null,2));
  } else if(fixed) {
    let warmup;
    await fixedRate({distributed:split,rates:sizes,seconds:20,endpoints,sql,schema,status,metrics,bulk,percentiles,round,
      save(result,isWarmup) {
        if(isWarmup) warmup=result;
        else results.push(result);
        writeFileSync(report, JSON.stringify({schema,instances,mode:'fixed',bulk,warmup,results},null,2)+'\n');
      }});
  } else for (const size of sizes) {
    await stage(size);
    if (results.at(-1).waitToInsertMs.p95 > 10000 && results.length < sizes.length) {
      console.warn('Paused ramp: p95 queue wait exceeded 10 seconds.');
      break;
    }
  }
} finally {
  metrics?.stop();
  for(const proxy of gateways)proxy.close();
  await shutdown(servers);
  gates?.db.close();
  gates?.redis.close();
  sql('drop schema '+schema+' cascade');
  docker('redis','redis-cli','del',schema);
}
