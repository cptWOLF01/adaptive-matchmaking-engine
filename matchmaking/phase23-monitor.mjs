import http from 'node:http';
import {once} from 'node:events';
import {timingSafeEqual} from 'node:crypto';
import {readFileSync} from 'node:fs';

const roles=['admission','worker','results'];
async function read(port,path){
  const r=await fetch('http://127.0.0.1:'+port+path,{headers:process.env.MM_PHASE25==='1'?{'X-Internal-Key':process.env.MM_INTERNAL_KEY}:{},signal:AbortSignal.timeout(3500)});
  if(!r.ok)throw Error('Unavailable');
  return r.json();
}
export async function sample({shard,routes}){
  const alerts=[],replicas={};
  await Promise.all(routes.flatMap((route,i)=>roles.map(async role=>{
    const port=route[role];
    route.health??={};
    let ok=false;
    try{
      if(port){
        const ready=await read(port,'/internal/ready');
        ok=ready.schema===shard.schema&&ready.queue===shard.schema&&ready.role===role.toUpperCase()
          &&(role!=='worker'||ready.workers===shard.workers/2);
      }
    }catch{}
    if(route[role]===port)route.health[role]=ok;
    replicas[role+i]=ok;
  })));
  for(const role of roles){
    const n=routes.filter((_,i)=>replicas[role+i]).length;
    if(n<2)alerts.push(role+(n?' degraded':' offline'));
  }
  const source=routes.find(r=>r.health.admission);
  let metrics=null;
  try{if(source)metrics=await read(source.admission,'/internal/metrics');}catch{}
  if(!metrics)alerts.push('Metrics unavailable');
  else{
    if(!metrics.redis)alerts.push('Redis unavailable');
    if(metrics.oldest>=60)alerts.push('Wait above 60s');
    if(metrics.connections>=metrics.capacity*.85)alerts.push('Connection pressure');
  }
  const workers=await Promise.all(routes.map(async r=>{
    if(!r.health.worker)return null;
    try{return await read(r.worker,'/api/worker');}catch{return null;}
  }));
  const failures=workers.reduce((n,w)=>n+(w?.failedTicks||0),0);
  if(workers.some((w,i)=>!w&&replicas['worker'+i]))alerts.push('Worker status unavailable');
  return {path:shard.path,replicas,alerts,metrics,failures,at:Date.now()};
}

export async function monitor(groups,key,port=8093){
  if(!key?.trim())throw Error('Missing dashboard key');
  const secret=Buffer.from(key);
  const page=readFileSync(new URL('./phase23-dashboard.html',import.meta.url));
  let timer,closed=false;
  const points=new Map();
  async function refresh(){
    await Promise.all(groups.map(async group=>{
      const row=await sample(group);
      const history=points.get(row.path)||[];
      if(history.length&&row.failures>history.at(-1).failures)row.alerts.push('Worker tick failed');
      history.push(row);
      points.set(row.path,history.slice(-60));
    }));
    if(!closed){timer=setTimeout(refresh,5000);timer.unref();}
  }
  const server=http.createServer((req,res)=>{
    res.setHeader('cache-control','no-store');
    res.setHeader('x-content-type-options','nosniff');
    res.setHeader('content-security-policy',"default-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; frame-ancestors 'none'");
    if(req.method!=='GET')return res.writeHead(405).end();
    if(req.url==='/')return res.writeHead(200,{'content-type':'text/html; charset=utf-8'}).end(page);
    if(req.url!=='/metrics')return res.writeHead(404).end();
    const token=Buffer.from(req.headers['x-ops-key']||'');
    if(token.length!==secret.length||!timingSafeEqual(token,secret))return res.writeHead(403).end();
    res.writeHead(200,{'content-type':'application/json'}).end(JSON.stringify([...points.values()]));
  });
  server.listen(port,'127.0.0.1');
  await once(server,'listening');
  await refresh();
  const base='http://127.0.0.1:'+server.address().port;
  console.log('Operations '+base);
  return {base,close(){closed=true;clearTimeout(timer);server.close();server.closeAllConnections();}};
}

