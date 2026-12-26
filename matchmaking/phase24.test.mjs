import {test} from 'node:test';
import {once} from 'node:events';
import http from 'node:http';
import assert from 'node:assert/strict';
import {configure,guard} from './phase24-security.mjs';
import {gateway} from './phase13-services.mjs';

function secrets(){
  const env={};
  for(const [i,n] of ['MM_BACKEND_KEY','MM_TELEMETRY_KEY','MM_RANKED_KEY','MM_INTEGRITY_KEY','MM_OPS_KEY','SPRING_DATASOURCE_PASSWORD'].entries())
    env[n]=String(i).repeat(32);
  return env;
}
test('release rejects missing or overlapping credentials',()=>{
  const env=secrets();
  assert.throws(()=>configure({}));
  assert.throws(()=>configure({...env,MM_TELEMETRY_KEY:env.MM_BACKEND_KEY}));
  configure(env);
  assert.equal(env.MM_INTERNAL_KEY.length,64);
});
test('gateway authenticates each role before forwarding and scrubs audit events',async t=>{
  const env=secrets(),events=[];
  configure(env);
  process.env.MM_INTERNAL_KEY=env.MM_INTERNAL_KEY;
  t.after(()=>delete process.env.MM_INTERNAL_KEY);
  const server=http.createServer((req,res)=>{
    req.resume();
    res.end(JSON.stringify({internal:req.headers['x-internal-key']===env.MM_INTERNAL_KEY,
      backend:req.headers['x-backend-key'],game:req.headers['x-game-key']}));
  });
  server.listen(0,'127.0.0.1');await once(server,'listening');
  t.after(()=>{server.close();server.closeAllConnections();});
  const port=server.address().port;
  const g=await gateway(new Map([['/local/ranked',{admission:port,worker:port,results:port}]]),0,
    guard(env,()=>100,e=>events.push(e)));
  t.after(()=>g.close());
  const call=(path,headers={},method='GET',body)=>fetch(g.base+'/local/ranked/api/'+path,{method,headers,body});
  const client={'x-backend-key':env.MM_BACKEND_KEY,'x-internal-key':'untrusted'};
  assert.equal((await call('players/1')).status,403);
  assert.deepEqual(await (await call('players/1',client)).json(),{internal:true});
  assert.equal((await call('queue',client)).status,403);
  assert.equal((await call('queue',client,'POST','[]')).status,415);
  assert.equal((await call('queue',client,'POST','x'.repeat(65537))).status,413);
  for(const [path,name,value] of [['worker','x-ops-key',env.MM_OPS_KEY],['ranked/rollout','x-ranked-key',env.MM_RANKED_KEY],
      ['integrity','x-integrity-key',env.MM_INTEGRITY_KEY]]){
    assert.equal((await call(path,client)).status,403);
    assert.equal((await call(path,{[name]:value})).status,200);
  }
  const result=await call('matches/abc/telemetry?winner=A',{'x-game-key':env.MM_TELEMETRY_KEY,'content-type':'application/json'},'PUT','{}');
  assert.equal((await result.json()).game,env.MM_TELEMETRY_KEY);
  assert.equal((await call('matches/abc',{'x-game-key':env.MM_TELEMETRY_KEY},'PUT')).status,403);
  assert.equal((await call('matches/abc/result?winner=A',{'x-game-key':env.MM_TELEMETRY_KEY},'PUT')).status,403);
  assert.ok(events.length>0);
  for(const value of Object.values(env))assert.ok(!JSON.stringify(events).includes(value));
});
test('shared budget rejects excess work and refills using a fake clock',()=>{
  const env=secrets();
  let clock=0;
  const check=guard(env,()=>clock,()=>{});
  const req={url:'/api/queue/solos',method:'POST',headers:{'x-backend-key':env.MM_BACKEND_KEY}};
  let status;
  const res={setHeader(){},once(){},writeHead(n){status=n;return this;},end(){}};
  const take=()=>check(req,res,['','/na/ranked','/api/queue/solos','queue'],false);
  for(let i=0;i<18;i++)assert.ok(take());
  assert.equal(take(),false);
  assert.equal(status,429);
  clock+=1000;
  assert.ok(take());
});

