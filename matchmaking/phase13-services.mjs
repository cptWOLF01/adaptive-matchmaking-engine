import http from 'node:http';
import {spawn} from 'node:child_process';
import {closeSync,openSync,readFileSync} from 'node:fs';
import {once} from 'node:events';
import {setTimeout as sleep} from 'node:timers/promises';

export function partition(region,mode) {
  for(const part of [region,mode]) if(typeof part!=='string'||!/^[a-z][a-z0-9]{0,15}$/.test(part)) throw Error('Invalid partition');
  return {schema:'mm_'+region+'_'+mode,path:'/'+region+'/'+mode};
}

// One routing table entry per isolated region and mode. Never accept an upstream
// host, database name or queue key from a request.
export async function gateway(routes,port=0,authorize=null) {
  // Keep the client leg alive across short audit pauses. Retire idle
  // upstream sockets before Tomcat closes them. Never replay a mutation.
  const agent=new http.Agent({keepAlive:true,maxSockets:160,maxFreeSockets:128,timeout:10000});
  const server=http.createServer({keepAliveTimeout:35000,headersTimeout:40000},(req,res)=>{
    const m=/^(\/[a-z0-9]+\/[a-z0-9]+)(\/api\/(players|queue|matches|worker|integrity|ranked)(?:\/[a-zA-Z0-9-]+){0,2})(\?.*)?$/.exec(req.url);
    const route=m&&routes.get(m[1]);
    if(!route||!['GET','POST','PUT','DELETE'].includes(req.method)){res.writeHead(404).end();return;}
    const manual=req.method==='PUT'&&/^\/api\/matches\/[a-fA-F0-9-]+$/.test(m[2]);
    if(authorize&&!authorize(req,res,m,manual))return;
    const type=m[3]==='worker'||manual?'worker':['matches','integrity','ranked'].includes(m[3])?'results':'admission';
    const port=route[type];
    if(!port){res.writeHead(503,{'retry-after':'1'}).end();return;}
    const headers=authorize?{'x-internal-key':process.env.MM_INTERNAL_KEY}:{};
    const auth=m[3]==='ranked'?['x-ranked-key']:m[3]==='integrity'?['x-integrity-key']:type==='results'?['x-game-key']:[];
    for(const key of ['content-type','content-length','accept',...auth])
      if(req.headers[key]!==undefined)headers[key]=req.headers[key];
    if(authorize){
      if(m[3]!=='matches'||req.method!=='PUT')delete headers['x-game-key'];
      if(m[3]==='ranked'&&req.method==='GET'&&m[2]!=='/api/ranked/rollout')delete headers['x-ranked-key'];
    }
    const upstream=http.request({host:'127.0.0.1',port,method:req.method,path:m[2]+(m[4]||''),agent,headers},reply=>{
      const response={};
      for(const name of ['content-length','content-type','retry-after'])
        if(reply.headers[name]!==undefined)response[name]=reply.headers[name];
      res.writeHead(reply.statusCode,response);
      reply.on('error',()=>res.destroy());
      reply.pipe(res);
    });
    upstream.on('error',()=>{if(res.headersSent)res.destroy();else res.writeHead(502).end();});
    upstream.setTimeout(30000,()=>upstream.destroy());
    res.on('close',()=>{if(!res.writableEnded)upstream.destroy();});
    req.on('error',()=>upstream.destroy());
    req.pipe(upstream);
  });
  if(authorize){server.requestTimeout=15000;server.headersTimeout=10000;server.maxConnections=512;server.maxRequestsPerSocket=1000;}
  server.listen(port,'127.0.0.1');
  await once(server,'listening');
  return {base:'http://127.0.0.1:'+server.address().port,close(){server.close();server.closeAllConnections();agent.destroy();}};
}

const stopping=new WeakSet();
export async function service({role,slot,servers,schema,gameKey,gates,parallelism,init=false,shard,reviewKey,rankedKey}) {
  if(stopping.has(servers))throw Error('Cluster stopping');
  if(!/^[a-z][a-z0-9_]{0,60}$/.test(schema)||!['worker','results','admission'].includes(role))throw Error('Invalid service');
  const log='target/'+schema+'-'+role+'-'+slot+'.log';
  const worker=role==='worker';
  const integrity=role==='results'&&!!reviewKey;
  const pool=worker?parallelism+2:role==='results'?10:8;
  const fd=openSync(log,'w');
  const child=spawn('java',['-Xmx384m','-XX:ActiveProcessorCount='+Math.max(2,worker?parallelism:3),
    '-jar',process.env.MM_PHASE25==='1'?'target/engine-phase25.jar':shard?.ha?'target/engine-phase23.jar':process.env.MM_PHASE20==='1'||rankedKey?'target/engine-phase20.jar':reviewKey?'target/engine-phase15.jar':shard?'target/engine-phase14.jar':'target/engine-phase13.jar','--server.port=0','--mm.role='+role.toUpperCase(),
    '--mm.integrity.enabled='+integrity,'--mm.competition.enabled='+(!!rankedKey&&role!=='admission'),
    ...(shard?.ha?['--mm.regional.enabled=true','--mm.sites='+shard.sites.join(',')]:[]),
    ...(shard?['--mm.queue.lanes='+shard.lanes,'--mm.shard.placement='+shard.placement,
      '--mm.worker.offset='+slot*parallelism]:[]),
    '--mm.worker.enabled='+worker,'--mm.worker.parallelism='+parallelism,
    '--mm.queue.async-removals='+worker,'--mm.telemetry.calibrated=true','--mm.telemetry.robust=true',
    ...(process.env.MM_PHASE25==='1'?['--server.error.include-message=never','--server.error.include-stacktrace=never','--spring.jackson.parser.strict-duplicate-detection=true']:[]),
    '--springdoc.api-docs.enabled=false','--springdoc.swagger-ui.enabled=false',
    '--spring.datasource.hikari.maximum-pool-size='+pool,'--spring.datasource.hikari.minimum-idle=1',
    '--spring.sql.init.mode='+(init&&!shard?'always':'never'),
    '--spring.datasource.url=jdbc:postgresql://127.0.0.1:'+(shard?.dbPort||gates?.db.port||process.env.MM_DB_PORT||15432)+'/'+(shard?.database||'matchmaking')+'?currentSchema='+schema+'&ApplicationName='+schema,
    '--spring.data.redis.port='+(shard?.redisPort||gates?.redis.port||56379),'--mm.queue-key='+schema
  ],{stdio:['ignore',fd,fd],windowsHide:true,env:{...process.env,
    MM_BACKEND_KEY:'',MM_OPS_KEY:'',MM_RANKED_KEY:role==='results'&&rankedKey?rankedKey:'',MM_INTEGRITY_KEY:integrity?reviewKey:'',MM_TELEMETRY_KEY:role==='admission'?'':gameKey}});
  closeSync(fd);servers.push(child);
  child.serviceRole=role;
  child.serviceSlot=slot;
  let problem;
  child.on('error',e=>problem=e);
  try {
  for(let i=0;i<300&&!problem&&child.exitCode===null&&!child.signalCode&&!stopping.has(servers);i++){
    const port=readFileSync(log,'utf8').match(/Tomcat started on port (\d+)/)?.[1];
    if(port){
      const response=await fetch('http://127.0.0.1:'+port+'/internal/ready',{headers:process.env.MM_PHASE25==='1'?{'X-Internal-Key':process.env.MM_INTERNAL_KEY}:{},signal:AbortSignal.timeout(5000)});
      if(!response.ok)throw Error('Readiness failed for '+log);
      const ready=await response.json();
      if(ready.role!==role.toUpperCase()||ready.schema!==schema||ready.queue!==schema)
        throw Error('Service partition mismatch for '+log);
      if(ready.workers!==(worker?parallelism:0)){await sleep(200);continue;}
      return {port:+port,child};
    }
    await sleep(500);
  }
  throw problem??Error('Unable to start '+log);
  }catch(error){
    if(child.pid&&child.exitCode===null&&!child.signalCode)child.kill();
    const index=servers.indexOf(child);
    if(index>=0)servers.splice(index,1);
    throw error;
  }
}

export async function cluster(opts) {
  const routes=[{},{}],{servers}=opts;
  async function launch(role,slot,init=false) {
    const {port,child}=await service({...opts,role,slot,init});
    if(stopping.has(servers)||child.exitCode!==null||child.signalCode)throw Error('Service stopped during startup');
    function publish(value){
      routes[slot][role]=value;
      if(routes[slot].health)routes[slot].health[role]=!!value;
      if(role==='results'&&!opts.shard?.ha)routes[1].results=value;
    }
    publish(port);
    if(opts.supervise)child.once('exit',async()=>{
      publish(null);
      for(let pause=500;!stopping.has(servers);pause=Math.min(30000,pause*2)){
        await sleep(pause,undefined,{ref:false});
        if(stopping.has(servers))return;
        try {await launch(role,slot);return;}
        catch(e){if(!stopping.has(servers))console.error('Restart failed',role,slot,e.message);}
      }
    });
    if(opts.supervise)child.once('exit',()=>{
      const index=servers.indexOf(child);
      if(index>=0)servers.splice(index,1);
    });
  }
  if(opts.shard?.ha){
    for(const role of ['worker','admission','results']){
      const starts=await Promise.allSettled([launch(role,0),launch(role,1)]);
      if(starts.every(s=>s.status==='rejected'))throw starts[0].reason;
      starts.forEach((s,slot)=>{
        if(s.status!=='rejected')return;
        console.error('Degraded startup',role,slot,s.reason.message);
        if(opts.supervise)void (async()=>{
          while(!stopping.has(servers)){
            await sleep(5000,undefined,{ref:false});
            if(stopping.has(servers))return;
            try{await launch(role,slot);return;}
            catch(e){console.error('Replica unavailable',role,slot,e.message);}
          }
        })();
      });
    }
  }else{
    await launch('worker',0,true);
    await Promise.all([launch('worker',1),launch('admission',0),launch('admission',1),launch('results',0)]);
  }
  // Persistent deployments use both admission processes from either listener.
  const balanced=routes.map((route,i)=>{
    let next=i;
    if(opts.shard?.ha)return resilientRoute(routes,i);
    return {
      get admission(){return routes[next++%2].admission||routes[next%2].admission;},
      get results(){return route.results;},
      get worker(){return route.worker||routes[1-i].worker;}
    };
  });
  return {routes,balanced,async replace(){
    if(opts.supervise)throw Error('Automatic supervision is enabled');
    await launch('worker',0);
  }};
}

export async function shutdown(servers) {
  stopping.add(servers);
  await Promise.all(servers.filter(s=>s.exitCode===null&&!s.signalCode&&s.pid).map(async s=>{
    const done=once(s,'exit');s.kill();await done;
  }));
}




export function resilientRoute(routes,i){
  let next=i;
  function choose(role,slot){
    for(const r of [routes[slot],routes[1-slot]])
      if(r[role]&&r.health?.[role]!==false)return r[role];
    return null;
  }
  return {
    get admission(){return choose('admission',next++%2);},
    get results(){return choose('results',i);},
    get worker(){return choose('worker',i);}
  };
}


