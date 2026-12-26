// Functional check only. One legacy party and two ten-player games.
import assert from 'node:assert/strict';
import {randomUUID} from 'node:crypto';
import {readFileSync} from 'node:fs';
import {setTimeout as sleep} from 'node:timers/promises';
import {execFileSync} from 'node:child_process';
import {gateway,service,shutdown} from './phase13-services.mjs';
import {depths,plan,prepare,resize,sql} from './phase14-storage.mjs';

const tag='t'+randomUUID().replaceAll('-','').slice(0,12);
const catalog='catalog_'+tag,key=randomUUID(),ticket=randomUUID();
const config={shards:[{db:'db',redis:'redis',connectionBudget:40},{db:'db2',redis:'redis2',connectionBudget:40}],
  queues:['ranked','casual'].map((mode,i)=>({region:tag,mode,db:i?'db2':'db',workers:2,lanes:4}))};
const {items}=plan(config);
const servers=[],routes=new Map();
let proxy;
function redis(item,...args){
  return execFileSync('docker',['compose','--profile','phase14','exec','-T',item.redis,'redis-cli',...args],
    {encoding:'utf8',windowsHide:true}).trim();
}
async function request(p,path,method='GET',body){
  const response=await fetch(proxy.base+p.path+'/api/'+path,{method,signal:AbortSignal.timeout(10000),
    headers:{'content-type':'application/json','x-game-key':key},body:body&&JSON.stringify(body)});
  assert(response.ok,method+' '+path+' '+response.status);
  return response.json();
}
try{
  const legacy=items[0].schema;
  sql('db',`create schema ${legacy};set search_path to ${legacy};
    ${readFileSync('src/main/resources/schema.sql','utf8')}
    insert into players(ticket,joined,ping) select '${ticket}',100,30 from generate_series(1,5);
    insert into queue_tickets(id,joined,attempted) values ('${ticket}',100,0);`);
  assert.throws(()=>prepare(config,{catalog,init:true}),/offline adoption/i);
  const shards=prepare(config,{catalog,init:true,adopt:true});
  assert.deepEqual(prepare(config,{catalog,init:true}),shards);
  assert.equal(sql('db',`select id from ${legacy}.queue_tickets;`),ticket);
  const changed=structuredClone(config);
  changed.queues[0].lanes=2;
  assert.throws(()=>prepare(changed,{catalog}),/Placement change/);
  resize(changed,tag+'/ranked',catalog);
  assert.equal(depths(items[0]).length,2);
  assert.equal(sql('db',`select id from ${legacy}.queue_tickets;`),ticket);
  resize(config,tag+'/ranked',catalog);
  assert.equal(depths(items[0]).length,4);
  assert.equal(sql('db',`select id from ${legacy}.queue_tickets;`),ticket);
  assert.notEqual(shards[0].dbPort,shards[1].dbPort);
  assert.notEqual(shards[0].redisPort,shards[1].redisPort);
  console.log('PASS explicit adoption, idempotent setup, stable placement and distinct storage');
  for(const shard of shards){
    const route={};
    // Only one replica per role for the check. Use the same launcher as the deployed cluster.
    await Promise.all(['worker','admission','results'].map(async role=>{
      const s=await service({servers,schema:shard.schema,shard,role,slot:0,parallelism:1,gameKey:key});
      route[role]=s.port;
    }));
    routes.set(shard.path,route);
  }
  proxy=await gateway(routes);
  for(const p of shards){
    const legacyQueue=p.schema===legacy;
    const members=[];
    for(let i=legacyQueue?5:0;i<10;i++){
      const player=await request(p,'players','POST');
      assert.equal(player.id,i+1);
      members.push({id:player.id,ping:30});
    }
    if(!legacyQueue)await request(p,'queue/solos','POST',members.slice(0,5));
    const status=await request(p,'worker');
    assert.equal(status.lanes,4);
    assert(status.globalFirstAttempts>0);
    const rows=depths(p);
    assert.equal(rows.length,4);
    assert.equal(rows.reduce((sum,r)=>sum+r.tickets,0),legacyQueue?1:5);
    assert.equal((await request(p,'matches')).length,0);
  }
  for(const p of shards){
    await request(p,'queue/solos','POST',Array.from({length:5},(_,i)=>({id:i+6,ping:30})));
    let game;
    for(let i=0;i<50&&!game;i++){
      await sleep(200);
      [game]=await request(p,'matches');
    }
    assert(game,'A sparse queue must form a game across lanes');
    const parties=[...game.teams.a,...game.teams.b];
    if(p.schema===legacy)assert(parties.some(group=>group.members.length===5));
    const stats=Object.fromEntries(parties.flatMap(x=>x.members).map(x=>
      [x.id,{role:'DUELIST',duels:{wins:6,attempts:12}}]));
    assert.equal(Object.keys(stats).length,10);
    for(let i=0;i<2;i++)await request(p,'matches/'+game.id+'/telemetry?winner=A','PUT',stats);
    assert.equal(sql(p.db,`select count(*) from ${p.schema}.players where calibration_games=1 and active_game is null and ticket is null;`),'10');
    assert(depths(p).every(x=>x.tickets===0));
    assert.equal(redis(p,'zcard',p.schema),'0');
    if(p.schema===legacy)assert.equal((await request(shards[1],'queue')).length,5);
  }
  console.log('PASS party preservation, queue isolation, lane fallback, exact result replay and empty queues');
}finally{
  proxy?.close();
  await shutdown(servers);
  for(const item of items){
    sql(item.db,'drop schema if exists '+item.schema+' cascade;');
    redis(item,'del',item.schema);
  }
  sql('db','drop schema if exists '+catalog+' cascade;');
}
