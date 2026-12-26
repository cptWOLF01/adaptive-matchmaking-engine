// Two disposable partitions and one game in each. No timed load generation.
import {randomUUID} from 'node:crypto';
import {execFileSync} from 'node:child_process';
import {setTimeout as sleep} from 'node:timers/promises';
import {once} from 'node:events';
import assert from 'node:assert/strict';
import {cluster,partition,gateway,shutdown} from './phase13-services.mjs';

const docker=(...args)=>execFileSync('docker',['compose','exec','-T',...args],{encoding:'utf8',windowsHide:true}).trim();
const sql=query=>docker('db','psql','-X','-qAt','-v','ON_ERROR_STOP=1','-U','matchmaking','-c',query);
const tag='t'+randomUUID().replaceAll('-','').slice(0,12);
const key=randomUUID(),created=[],servers=[],routes=new Map();
let proxy;
async function eventually(fn){
  const end=Date.now()+60000;
  do {
    const result=await fn();
    if(result)return result;
    await sleep(200);
  }while(Date.now()<end);
  throw Error('Expected state was never reached');
}
async function api(path,method='GET',body,secret,expected=200){
  const result=await fetch(proxy.base+path,{method,signal:AbortSignal.timeout(10000),
    headers:{'Content-Type':'application/json',...(secret?{'X-Game-Key':secret}:{})},
    body:body===undefined?undefined:JSON.stringify(body)});
  const text=await result.text();
  assert.equal(result.status,expected,method+' '+path+' '+text.slice(0,150));
  if(expected<300&&text)return JSON.parse(text);
}
try{
  for(const mode of ['ranked','casual']){
    const p=partition(tag,mode);
    sql('create schema '+p.schema);
    created.push(p);
    const lab=await cluster({servers,schema:p.schema,gameKey:key,parallelism:1,supervise:true});
    p.lab=lab;
    routes.set(p.path,lab.balanced[0]);
  }
  proxy=await gateway(routes);
  const [first,second]=created;
  for(const p of created){
    const root=p.path+'/api';
    p.members=[];
    for(let i=0;i<10;i++){
      const player=await api(root+'/players','POST',undefined,null,201);
      p.members.push({id:player.id,ping:35});
    }
    await api(root+'/queue/solos','POST',p.members.slice(0,5),null,201);
  }
  assert.deepEqual(first.members,second.members);
  const victim=servers.find(child=>child.serviceRole==='worker');
  const exited=once(victim,'exit');
  victim.kill('SIGKILL');
  await exited;
  assert.equal(first.lab.routes[0].worker,null);
  assert((await api(first.path+'/api/worker')).enabled);
  for(const p of created){
    assert.equal((await api(p.path+'/api/queue')).length,5);
    assert.equal((await api(p.path+'/api/matches')).length,0);
    assert.equal(docker('redis','redis-cli','zcard',p.schema),'5');
  }
  for(const p of created){
    const root=p.path+'/api';
    await api(root+'/queue/solos','POST',p.members.slice(5),null,201);
    const game=await eventually(async()=> (await api(root+'/matches'))[0]);
    const path=root+'/matches/'+game.id+'/telemetry?winner=A';
    const stats=Object.fromEntries(p.members.map(m=>[m.id,{role:'DUELIST',duels:{wins:6,attempts:12}}]));
    await api(path,'PUT',stats,'incorrect',403);
    await api(path,'PUT',stats,key);
    await api(path,'PUT',stats,key);
    assert.equal(sql('select count(*) from '+p.schema+'.players where calibration_games=1 and active_game is null and ticket is null'),'10');
    await eventually(()=>docker('redis','redis-cli','zcard',p.schema)==='0');
    if(p===first)assert.equal((await api(second.path+'/api/queue')).length,5);
  }
  await eventually(()=>first.lab.routes[0].worker);
  assert((await api(first.path+'/api/worker')).enabled);
  assert.equal(servers.length,10);
  console.log('PASS partition isolation, automatic replacement, completion, authentication and replay');
}finally{
  proxy?.close();
  await shutdown(servers);
  for(const {schema} of created){
    sql('drop schema '+schema+' cascade');
    docker('redis','redis-cli','del',schema);
  }
}
