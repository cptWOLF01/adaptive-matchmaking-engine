import {test} from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import {once} from 'node:events';
import {gateway,partition} from './phase13-services.mjs';
import {sendLoad} from './fixed-rate.mjs';

async function fixture(t,fn){
  const server=http.createServer(fn);
  server.listen(0,'127.0.0.1');
  await once(server,'listening');
  t.after(()=>{server.close();server.closeAllConnections();});
  return server.address().port;
}

test('routes by region, mode and service and only forwards game keys to results',async t=>{
  const routes=new Map();
  const schemas=new Set();
  for(const pair of [['na','ranked'],['na','casual'],['eu','ranked']]){
    const p=partition(...pair);
    schemas.add(p.schema);
    const route={};
    for(const role of ['admission','worker','results']){
      route[role]=await fixture(t,(req,res)=>res.end([p.path,role,req.url,req.headers['x-game-key']].join('|')));
    }
    routes.set(p.path,route);
  }
  assert.equal(schemas.size,3);
  assert.throws(()=>partition('na','ranked;'));
  assert.throws(()=>partition('na',undefined));
  const g=await gateway(routes);t.after(()=>g.close());
  const get=path=>fetch(g.base+path,{headers:{'x-game-key':'fixture'}});
  for(const key of routes.keys()){
    assert.equal(await (await get(key+'/api/queue')).text(),key+'|admission|/api/queue|');
    assert.equal(await (await get(key+'/api/worker')).text(),key+'|worker|/api/worker|');
    const manual=await fetch(g.base+key+'/api/matches/abc',{method:'PUT',headers:{'x-game-key':'fixture'}});
    assert.equal(await manual.text(),key+'|worker|/api/matches/abc|');
    assert.equal(await (await get(key+'/api/matches/abc/telemetry?winner=A')).text(),key+'|results|/api/matches/abc/telemetry?winner=A|fixture');
  }
  assert.equal((await get('/unknown/ranked/api/queue')).status,404);
  assert.equal((await get('/na/ranked/internal/ready')).status,404);
  routes.get('/na/ranked').results=null;
  assert.equal((await get('/na/ranked/api/matches')).status,503);
});

test('idle gateway connections survive the old five-second timeout',async t=>{
  const port=await fixture(t,(req,res)=>res.end('ok'));
  const proxy=await gateway(new Map([['/na/ranked',{admission:port}]]));
  const agent=new http.Agent({keepAlive:true,maxSockets:1});
  t.after(()=>{agent.destroy();proxy.close();});
  const get=()=>new Promise((resolve,reject)=>{
    const request=http.get(proxy.base+'/na/ranked/api/queue',{agent},res=>{
      res.resume();
      res.on('end',()=>resolve([res.statusCode,request.reusedSocket]));
    });
    request.on('error',reject);
  });
  assert.deepEqual(await get(),[200,false]);
  await new Promise(resolve=>setTimeout(resolve,5500));
  assert.deepEqual(await get(),[200,true]);
});

test('two issuers partition an odd number of packets without overlap',async t=>{
  const port=await fixture(t,async(req,res)=>{
    let body='';for await(const part of req)body+=part;
    res.writeHead(201).end(JSON.stringify(JSON.parse(body).map(p=>({members:[p],joinedMillis:Date.now()}))));
  });
  const epoch=Date.now()+50;
  const results=await Promise.all([0,1].map(index=>sendLoad({index,count:2,offset:20,n:22,
    packet:2,rate:44,duration:0.5,epoch,endpoints:['http://127.0.0.1:'+port]})));
  assert.deepEqual(results.flatMap(x=>[...x.joined.keys()]).sort((a,b)=>a-b),Array.from({length:22},(_,i)=>21+i));
});

test('integrity key only reaches review endpoints on results',async t=>{
  const port=await fixture(t,(req,res)=>res.end([req.headers['x-integrity-key'],req.headers['x-game-key']].join('|')));
  const key=partition('na','ranked').path;
  const g=await gateway(new Map([[key,{results:port,admission:port}]]));
  t.after(()=>g.close());
  for(const [path,expected] of [['integrity/42/reviews','private|'],['integrity?limit=5','private|'],
      ['matches/abc/telemetry','|game'],['queue','|']]){
    const response=await fetch(g.base+key+'/api/'+path,{headers:{'x-integrity-key':'private','x-game-key':'game'}});
    assert.equal(await response.text(),expected);
  }
});

test('ranked operations isolate admin credentials',async t=>{
  const port=await fixture(t,(req,res)=>res.end([req.headers['x-ranked-key'],req.headers['x-game-key'],req.headers['x-integrity-key']].join('|')));
  const key=partition('na','ranked').path;
  const g=await gateway(new Map([[key,{results:port,admission:port}]]));
  t.after(()=>g.close());
  for(const [path,expected] of [['ranked/rollout?percent=0','admin||'],['ranked/players/42?season=1','admin||'],
      ['integrity','||review'],['matches/abc/telemetry','|game|'],['queue','||']]){
    const response=await fetch(g.base+key+'/api/'+path,{headers:{'x-ranked-key':'admin','x-game-key':'game','x-integrity-key':'review'}});
    assert.equal(await response.text(),expected);
  }
});
