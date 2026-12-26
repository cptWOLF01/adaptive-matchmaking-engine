import {test} from 'node:test';
import assert from 'node:assert/strict';
import {once} from 'node:events';
import http from 'node:http';
import {readFileSync} from 'node:fs';
import {monitor,sample} from './phase23-monitor.mjs';
import {resilientRoute,gateway} from './phase13-services.mjs';
import {plan} from './phase14-storage.mjs';

test('regional manifest budgets redundant results pools and restricts sites',()=>{
  const config=JSON.parse(readFileSync('phase23.json'));
  assert.deepEqual(plan(config).items.map(i=>i.connections),[44,42]);
  config.queues[0].sites=['east','east'];
  assert.throws(()=>plan(config));
});
test('monitor, replica removal, fail closed and recovery',async t=>{
  const routes=[{},{}],shard={path:'/na/ranked',schema:'mm_na_ranked',workers:2};
  const bad=new Set();
  for(const [i,route] of routes.entries())for(const role of ['results','worker','admission']){
    const server=http.createServer((req,res)=>{
      if(req.url==='/internal/ready')return res.end(JSON.stringify({schema:bad.has(i)?'wrong':shard.schema,queue:shard.schema,role:role.toUpperCase(),workers:1}));
      if(req.url==='/internal/metrics')return res.end(JSON.stringify({oldest:65,redis:false,sites:[]}));
      if(req.url==='/api/worker')return res.end('{"failedTicks":0}');
      res.end(role+i);
    });
    server.listen(0,'127.0.0.1');await once(server,'listening');
    route[role]=server.address().port;
    t.after(()=>{server.close();server.closeAllConnections();});
  }
  const group={routes,shard},ops=await monitor([group],'key',0);
  t.after(()=>ops.close());
  const page=await (await fetch(ops.base)).text();
  assert.match(page,/Matchmaking operations/);
  new Function(page.split('<script>')[1].split('</script>')[0]);
  assert.equal((await fetch(ops.base+'/metrics')).status,403);
  const data=await (await fetch(ops.base+'/metrics',{headers:{'X-Ops-Key':'key'}})).json();
  assert.deepEqual(data[0][0].alerts,['Redis unavailable','Wait above 60s']);
  const g=await gateway(new Map([[shard.path,resilientRoute(routes,0)]]));
  t.after(()=>g.close());
  const get=path=>fetch(g.base+shard.path+'/api/'+path);
  assert.equal(await (await get('matches/abc/location')).text(),'results0');
  bad.add(0);await sample(group);
  for(const [path,body] of [['queue/regions','admission1'],['matches/abc/location','results1'],['worker','{"failedTicks":0}']])
    assert.equal(await (await get(path)).text(),body);
  bad.add(1);await sample(group);
  assert.equal((await get('queue')).status,503);
  bad.clear();await sample(group);
  assert.equal(await (await get('matches/abc/location')).text(),'results0');
});
