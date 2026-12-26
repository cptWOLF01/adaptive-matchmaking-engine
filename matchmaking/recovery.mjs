import {createServer,connect} from 'node:net';
import {once} from 'node:events';
import {setTimeout as sleep} from 'node:timers/promises';
import assert from 'node:assert/strict';

// Loopback-only test relays. Drop sockets belonging to this run, never stop shared services.
async function relay(port) {
  const clients=new Set();
  let blocked=false;
  const server=createServer(client=>{
    if(blocked) {client.destroy();return;}
    const remote=connect({host:'127.0.0.1',port});
    clients.add(client);
    client.on('error',()=>client.destroy());
    remote.on('error',()=>remote.destroy());
    client.on('close',()=>{clients.delete(client);remote.destroy();});
    remote.on('close',()=>client.destroy());
    client.pipe(remote).pipe(client);
  });
  server.listen(0,'127.0.0.1');
  await once(server,'listening');
  function cut(){blocked=true;for(const c of clients)c.destroy();}
  return {port:server.address().port,cut,restore(){blocked=false;},close(){cut();server.close();}};
}
export async function openGates(){
  return {db:await relay(Number(process.env.MM_DB_PORT||15432)),redis:await relay(56379)};
}

async function until(read,ready,ms=30000) {
  const end=performance.now()+ms;
  while(performance.now()<end) {
    const value=await read();
    if(ready(value)) return value;
    await sleep(150);
  }
  throw Error('Recovery deadline exceeded for '+ready);
}

export async function exercise({servers,endpoints,launch,gates,request,gameKey,sql,schema,docker,startMonitor,scale,save}) {
  const data={mode:'recovery',checks:[],minutes:[]};
  function mark(check){data.checks.push(check);save(data);console.log(check);}
  const query=q=>sql('set search_path to '+schema+'; '+q);
  const count=(table,condition='true')=>Number(query('select count(*) from '+table+' where '+condition));
  const index=()=>docker('redis','redis-cli','zrange',schema,'0','-1').split('\n').filter(Boolean);
  const join=(ids,i=0)=>request('/queue/solos',ids.map(id=>({id,ping:35})),endpoints[i]);
  const size=scale?400:100;
  const ids=query('insert into players(rating) select 1500 from generate_series(1,'+size+') returning id').split('\n').map(Number).sort((a,b)=>a-b);
  const games=async()=> (await request('/matches',undefined,endpoints[0])).filter(g=>!g.winner);
  async function finish(game,i=0) {
    const members=[...game.teams.a,...game.teams.b].flatMap(p=>p.members);
    assert.equal(members.length,10);
    const stats=Object.fromEntries(members.map(p=>[p.id,{role:'DUELIST',duels:{wins:6,attempts:12}}]));
    const response=await fetch(endpoints[i]+'/matches/'+game.id+'/telemetry?winner=A',{
      method:'PUT',body:JSON.stringify(stats),headers:{'X-Game-Key':gameKey,'Content-Type':'application/json'},
      signal:AbortSignal.timeout(15000)});
    await response.text();
    assert.equal(response.status,200);
  }

  // Kill only a child of this harness while its acknowledged tickets are still queued.
  await join(ids.slice(0,9),0);
  const exited=once(servers[0],'exit');
  servers[0].kill('SIGKILL');
  await exited;
  endpoints.shift();
  await join(ids.slice(9,10));
  const [game]=await until(games,g=>g.length===1);
  await finish(game);
  await launch(2);
  await finish(game,1);
  assert.equal(count('players','calibration_games=1'),10);
  mark('Worker crash, replacement and result replay');

  gates.redis.cut();
  await join(ids.slice(0,9));
  await join(ids.slice(9,10),1);
  await finish((await until(games,g=>g.length===1))[0]);
  const partial=await join(ids.slice(0,5));
  const stale='00000000-0000-0000-0000-000000000001';
  docker('redis','redis-cli','zadd',schema,'1',stale);
  gates.redis.restore();
  const expect=partial.map(p=>p.id).sort();
  await until(index,keys=>keys.sort().join()===expect.join(),45000);
  mark('Redis disconnect, PostgreSQL fallback and index reconciliation');

  gates.db.cut();
  try {
    await assert.rejects(join(ids.slice(5,10),1),/HTTP 5/);
    assert.equal(count('queue_tickets'),5);
  } finally { gates.db.restore(); }
  await until(async()=>{try{return await request('/queue',undefined,endpoints[0]);}catch{return null;}},q=>q?.length===5);
  await join(ids.slice(5,10),1);
  const [pending]=await until(games,g=>g.length===1);
  await Promise.all([finish(pending),finish(pending,1)]);
  assert.equal(count('players','calibration_games=3'),10);
  assert.equal(count('games','winner is not null'),3);
  mark('Database disconnect, reconnect and concurrent result retries');

  // Closed-loop soak. Each wave must complete before reusing these players.
  const metrics=startMonitor();
  let round=0,peak=0,total=0;
  const seen=new Set();
  const duration=Number(process.env.MM_SOAK_SECONDS||600);
  assert(Number.isInteger(duration)&&duration>=1&&duration<=3600);
  const before=await Promise.all(endpoints.map(url=>request('/worker',undefined,url)));
  const start=performance.now();
  const waves=[];
  let pacedRounds=0;
  let previousStage='';
  function distribution(values) {
    const sorted=[...values].sort((a,b)=>a-b);
    return {p50:sorted[Math.ceil(.50*sorted.length)-1],p95:sorted[Math.ceil(.95*sorted.length)-1],max:sorted.at(-1)};
  }
  while(performance.now()-start<duration*1000) {
    const sent=performance.now();
    const paced=!scale||sent-start<duration*1000/3;
    const players=paced?100:size;
    const stage=paced?'paced':'continuous';
    if(stage!==previousStage) {metrics?.phase(players,stage);previousStage=stage;}
    if(paced) pacedRounds++;
    await Promise.all(Array.from({length:players/50},(_,i)=>join(ids.slice(50*i,50*i+50),i%2)));
    const active=await until(games,g=>g.length===players/10);
    const unique=new Set();
    for(const game of active) {
      assert(!seen.has(game.id));
      seen.add(game.id);
      for(const p of [...game.teams.a,...game.teams.b]) for(const m of p.members) unique.add(m.id);
    }
    assert.equal(unique.size,players);
    assert(ids.slice(0,players).every(id=>unique.has(id)));
    await Promise.all(active.map((g,i)=>finish(g,i%2)));
    const latency=performance.now()-sent;
    peak=Math.max(latency,peak);
    total+=latency;
    waves.push(latency);
    round++;
    if (paced && latency<1000) await sleep(1000-latency);
    const elapsed=(performance.now()-start)/1000;
    if (elapsed>=(data.minutes.length+1)*60) {
      data.minutes.push({elapsed,round,stage,games:seen.size,peakWaveMs:peak});
      save(data);console.log('Soak',round);
    }
  }
  const seconds=(performance.now()-start)/1000;
  metrics?.phase(size,'audit');
  const after=await Promise.all(endpoints.map(url=>request('/worker',undefined,url)));
  const failures=after.reduce((n,w,i)=>n+w.failedTicks-before[i].failedTicks,0);
  assert.equal(count('games','winner is not null'),seen.size+3);
  assert.equal(count('players','calibration_games='+round+'+case when id<=10 then 3 when id>100 then -'+pacedRounds+' else 0 end and active_game is null and ticket is null'),size);
  assert.equal(count('queue_tickets'),0);
  await until(index,keys=>!keys.length);
  const matchesByWorker=after.flatMap((w,i)=>w.workerCounts?.map((c,j)=>c-before[i].workerCounts[j])??[w.matchesCreated-before[i].matchesCreated]);
  assert.equal(matchesByWorker.reduce((a,b)=>a+b,0),seen.size);
  data.soak={seconds,rounds:round,playersPerWave:scale?[100,size]:100,completedGames:seen.size,
    pacedRounds,matchedInPaced:10*pacedRounds,continuousRounds:round-pacedRounds,
    pacedWaveMs:distribution(waves.slice(0,pacedRounds)),continuousWaveMs:distribution(waves.slice(pacedRounds)),
    matchesByWorker,completedPlayerUpdates:seen.size*10,averageWaveMs:total/round,peakWaveMs:peak,
    playersPerSecond:seen.size*10/seconds,failedTicks:failures,remaining:0};
  mark('All admitted players accounted for after sustained play');
}
