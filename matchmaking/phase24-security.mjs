import {randomBytes,timingSafeEqual} from 'node:crypto';

export function configure(env=process.env){
  const names=['MM_BACKEND_KEY','MM_TELEMETRY_KEY','MM_RANKED_KEY','MM_INTEGRITY_KEY','MM_OPS_KEY','SPRING_DATASOURCE_PASSWORD'];
  const keys=names.map(n=>env[n]);
  if(keys.some(k=>typeof k!=='string'||!/^[A-Za-z0-9_-]{32,128}$/.test(k))||new Set(keys).size!==keys.length)
    throw Error('Supply distinct 32-128 character secrets for '+names.join(', '));
  env.MM_INTERNAL_KEY=randomBytes(32).toString('hex');
  return guard(env);
}
export function guard(env,now=()=>performance.now(),audit=e=>console.info(JSON.stringify(e))){
  const limits={backend:300,game:150,ranked:10,integrity:20,ops:10};
  const buckets=new Map();
  function take(name,rate,cost=1){
    const at=now();
    const b=buckets.get(name)??{balance:rate*2,at};
    b.balance=Math.min(rate*2,b.balance+(at-b.at)*rate/1000);
    b.at=at;
    buckets.set(name,b);
    if(b.balance<cost)return false;
    b.balance-=cost;
    return true;
  }
  const roles={
    backend:['x-backend-key',env.MM_BACKEND_KEY],game:['x-game-key',env.MM_TELEMETRY_KEY],
    ranked:['x-ranked-key',env.MM_RANKED_KEY],integrity:['x-integrity-key',env.MM_INTEGRITY_KEY],
    ops:['x-ops-key',env.MM_OPS_KEY]
  };
  for(const pair of Object.values(roles))pair[1]=Buffer.from(pair[1]);
  return function authorize(req,res,m,manual){
    const write=req.method!=='GET';
    const role=m[3]==='integrity'?'integrity':m[3]==='worker'?'ops':
      m[3]==='ranked'&&(write||m[2]==='/api/ranked/rollout')?'ranked':
      m[3]==='matches'&&write?'game':'backend';
    const start=now();
    res.setHeader('cache-control','no-store');
    res.setHeader('x-content-type-options','nosniff');
    const reject=code=>{
      if(code===429)res.setHeader('retry-after','1');
      res.writeHead(code,{'connection':'close'}).end();
      return false;
    };
    const [header,expected]=roles[role];
    const given=Buffer.from(req.headers[header]??'');
    const ok=given.length===expected.length&&timingSafeEqual(given,expected);
    if(!ok&&!take('denied',30))return reject(429);
    res.once('finish',()=>{
      if(write||res.statusCode>=400||role!=='backend')audit({time:new Date().toISOString(),role,
        partition:m[1],area:m[3],method:req.method,status:res.statusCode,ms:Math.round(now()-start)});
    });
    if(!ok)return reject(403);
    if((m[3]==='matches'&&write&&!/^\/api\/matches\/[a-fA-F0-9-]+\/telemetry$/.test(m[2]))||manual||m[2]==='/api/queue'&&!write||m[2]==='/api/matches'&&!write)return reject(403);
    if(!take(role,limits[role],m[2]==='/api/queue/solos'?32:1))return reject(429);
    if(req.url.length>1024)return reject(414);
    if(req.headers['transfer-encoding']||req.headers['content-encoding'])return reject(415);
    const length=Number(req.headers['content-length']||0);
    if(length>65536)return reject(413);
    if(length&&(!write||!/^application\/json(?:\s*;\s*charset=utf-8)?$/i.test(req.headers['content-type']||'')))return reject(415);
    return true;
  };
}

