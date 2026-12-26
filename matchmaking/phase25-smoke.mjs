import {randomUUID} from 'node:crypto';
import assert from 'node:assert/strict';
import {service,shutdown,gateway} from './phase13-services.mjs';
import {configure} from './phase24-security.mjs';
import {sql} from './phase14-storage.mjs';

const schema='smoke_'+randomUUID().replaceAll('-',''),servers=[];
const env={SPRING_DATASOURCE_PASSWORD:randomUUID()};
for(const name of ['MM_BACKEND_KEY','MM_TELEMETRY_KEY','MM_RANKED_KEY','MM_INTEGRITY_KEY','MM_OPS_KEY'])env[name]=randomUUID();
const security=configure(env);
process.env.MM_INTERNAL_KEY=env.MM_INTERNAL_KEY;
process.env.MM_PHASE25='1';
let listener;
sql('db','create schema '+schema);
try{
  const {port}=await service({schema,servers,role:'admission',slot:0,parallelism:1,init:true,gameKey:env.MM_TELEMETRY_KEY});
  const direct='http://127.0.0.1:'+port;
  assert.equal((await fetch(direct+'/api/players',{method:'POST'})).status,403);
  listener=await gateway(new Map([['/test/ranked',{admission:port}]]),0,security);
  const url=listener.base+'/test/ranked/api/players';
  assert.equal((await fetch(url,{method:'POST'})).status,403);
  const r=await fetch(url,{method:'POST',headers:{'X-Backend-Key':env.MM_BACKEND_KEY}});
  assert.equal(r.status,201);
  assert.equal((await r.json()).id,1);
  console.log('Release service and gateway smoke passed');
}finally{
  listener?.close();
  await shutdown(servers);
  sql('db','drop schema '+schema+' cascade;');
}
