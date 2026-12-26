import {fork} from 'node:child_process';
import http from 'node:http';
import {setTimeout as sleep} from 'node:timers/promises';

const cap=256;
const agent=new http.Agent({keepAlive:true,maxSockets:cap,maxFreeSockets:cap});

function submit(url,id,count) {
  return new Promise((resolve,reject)=>{
    const body=JSON.stringify(Array.from({length:count},(_,i)=>({id:id+i,ping:20+(id+i)%60})));
    const req=http.request(url+(count===1?'/queue':'/queue/solos'),{method:'POST',agent,headers:{
      'content-type':'application/json','content-length':Buffer.byteLength(body)
    }},res=>{
      let data='';
      res.on('data',chunk=>data+=chunk);
      res.on('error',reject);
      res.on('end',()=>{
        if(res.statusCode!==201) return reject(Error('HTTP '+res.statusCode));
        try {
          const tickets=count===1?[JSON.parse(data)]:JSON.parse(data);
          if(tickets.length!==count||tickets.some((t,i)=>t.members.length!==1||t.members[0].id!==id+i))
            throw Error('Wrong player');
          resolve(tickets);
        } catch(e){reject(e);}
      });
    });
    req.on('error',reject);
    req.setTimeout(30000,()=>req.destroy(Error('timeout')));
    req.end(body);
  });
}

export async function sendLoad({n,packet,epoch,duration,rate,offset,endpoints,index,count}) {
  const pending=new Set(),joined=new Map(),latency=[],lags=[],errors={};
  let dropped=0,peak=0,next=index*packet,acceptedByDeadline=0;
  const start=performance.now()+(epoch-Date.now()),stop=start+duration*1000;
  const cpu=process.cpuUsage();
  await sleep(Math.max(0,start-performance.now()-1));
  let previous=start,maxGapMs=0;
  while(next<n) {
    const now=performance.now();
    maxGapMs=Math.max(maxGapMs,now-previous);
    previous=now;
    if(now>=stop) { dropped+=packet*Math.ceil((n-next)/(packet*count)); break; }
    const due=Math.min(n,Math.floor((now-start)*rate/1000)+1);
    while(next<due) {
      const slot=next,id=offset+slot+1;
      next+=packet*count;
      const sent=performance.now(), lag=sent-start-slot*1000/rate;
      if(pending.size>=cap/count || lag>100 || sent>=stop) { dropped+=packet;continue; }
      lags.push(lag);
      const task=submit(endpoints[(slot/packet)%endpoints.length],id,packet).then(tickets=>{
        const end=performance.now();
        if(end<=stop)acceptedByDeadline+=packet;
        latency.push(end-sent);
        tickets.forEach((ticket,i)=>joined.set(id+i,ticket.joinedMillis));
      }).catch(e=>errors[e.message]=(errors[e.message]??0)+packet).finally(()=>pending.delete(task));
      pending.add(task);
      peak=Math.max(peak,pending.size);
    }
    await sleep(1);
  }
  await Promise.all(pending);
  const usage=process.cpuUsage(cpu);
  return {joined,latency,lags,errors,dropped,peak,acceptedByDeadline,
    stats:{index,pid:process.pid,dispatched:lags.length*packet,accepted:joined.size,dropped,peak,maxGapMs,
      cpuMs:(usage.user+usage.system)/1000,peakKiB:process.resourceUsage().maxRSS}};
}

// Use IPC with advanced serialization to keep the per-player timestamps exact.
async function sender() {
  const child=fork(new URL('./phase13-issuer.mjs',import.meta.url),[],{
    serialization:'advanced',windowsHide:true,execArgv:['--max-old-space-size=512']});
  let resolve,reject;
  const receive=()=>new Promise((ok,fail)=>{resolve=ok;reject=fail;});
  const ready=receive();
  child.on('message',data=>data.failure?reject(Error(data.failure)):resolve(data));
  child.on('error',e=>reject(e));
  child.on('exit',code=>reject(Error('Issuer exited '+code)));
  await ready;
  return {run(args){
    if(!child.connected)throw Error('Issuer unavailable');
    const reply=receive();child.send(args);return reply;
  },close(){child.kill();}};
}

export async function fixedRate({distributed=false,rates,seconds,endpoints,sql,schema,status,metrics,bulk,percentiles,round,save}) {
  const stages=[[200,5],...rates.map(rate=>[rate,seconds])];
  const total=stages.reduce((sum,[rate,duration])=>sum+rate*duration,0);
  sql('insert into '+schema+'.players(rating) select 1500 from generate_series(1,'+total+')');
  let offset=0;
  const senders=[];
  try {
    if(distributed){for(let i=0;i<2;i++)senders.push(await sender());}
    else senders.push({run:sendLoad,close:()=>agent.destroy()});
    for (const [rate,duration] of stages) {
      const warmup=offset===0;
      const before=await status();
      // Bound audit memory to this stage even on million-player runs.
      const boundary=sql('select clock_timestamp()');
      const n=rate*duration;
      const packet=bulk?Math.min(50,rate/50):1;
      if(!Number.isInteger(packet)||packet<1)throw Error('Bulk rates must be multiples of 50');
      const joined=new Map(),latency=[],lags=[],errors={};
      let dropped=0,peak=0,acceptedByDeadline=0;
      const epoch=Date.now()+(distributed?300:0);
      const stop=performance.now()+epoch-Date.now()+duration*1000;
      const args={n,packet,epoch,duration,rate,offset,endpoints,count:senders.length};
      const replies=senders.map((s,index)=>s.run({...args,index}));
      if(distributed)await sleep(Math.max(0,epoch-Date.now()));
      metrics?.phase(n,warmup?'warmup':'join');
      const parts=await Promise.all(replies);
      for(const p of parts){
        dropped+=p.dropped;
        peak+=p.peak;
        acceptedByDeadline+=p.acceptedByDeadline;
        for(const [id,t] of p.joined)joined.set(id,t);
        for(const ms of p.latency)latency.push(ms);
        for(const ms of p.lags)lags.push(ms);
        for(const [key,v] of Object.entries(p.errors))errors[key]=(errors[key]??0)+v;
      }
      if(dropped+lags.length*packet!==n||joined.size+Object.values(errors).reduce((a,b)=>a+b,0)!==lags.length*packet)
        throw Error('Incomplete generator accounting');
      let worker=await status();
      while(worker.matchesCreated-before.matchesCreated<Math.floor(joined.size/10)
          && performance.now()<stop+90000 && worker.failedTicks===before.failedTicks) {
        await sleep(200);
        worker=await status();
      }
      const drained=performance.now();
      metrics?.phase(n,'audit');
      const data=sql("select (extract(epoch from created_at)*1000)::bigint,snapshot from "+schema+".games where created_at>='"+boundary+"'::timestamptz");
      const seen=new Set(),queueWait=[],scheduledWait=[],events=[];
      let duplicates=0,invalid=0,byDeadline=0;
      for (const row of data.split('\n').filter(Boolean)) {
        const [stamp,json]=row.split('|'),game=JSON.parse(json),time=Number(stamp);
        const teams=[game.a,game.b].map(side=>side.flatMap(p=>p.members.map(m=>m.id)));
        const ids=teams.flat();
        if(!ids.some(id=>id>offset)) continue;
        if(teams.some(t=>t.length!==5)||ids.some(id=>!joined.has(id))) invalid++;
        for(const id of ids) {
          if(seen.has(id))duplicates++;
          seen.add(id);
          if(time<=epoch+duration*1000)byDeadline++;
          queueWait.push(time-joined.get(id));
          scheduledWait.push(time-epoch-Math.floor((id-offset-1)/packet)*packet*1000/rate);
          events.push([joined.get(id),1],[time,-1]);
        }
      }
      let depth=0,peakQueue=0;
      for(const [,change] of events.sort((a,b)=>a[0]-b[0]||b[1]-a[1])) {
        depth+=change;peakQueue=Math.max(depth,peakQueue);
      }
      const tickets=sql('select id from '+schema+'.queue_tickets').split('\n').filter(Boolean);
      // Per-issuer peaks need not occur simultaneously.
      const concurrency=distributed?{issuers:parts.map(p=>p.stats),peakUpperBound:peak}:{peak};
      const result={...concurrency,rate,duration,players:n,packet,cap,dispatched:lags.length*packet,dropped,
        accepted:joined.size,acceptedByDeadline,errors,matched:seen.size,byDeadline,
        matchedPerSec:round(byDeadline/duration),admittedPerSec:round(acceptedByDeadline/duration),
        schedulerLagMs:percentiles(lags),joinMs:percentiles(latency),waitToInsertMs:percentiles(queueWait),
        scheduledToInsertMs:percentiles(scheduledWait),peakQueue,drainSeconds:round(Math.max(0,drained-stop)/1000),
        remaining:tickets.length,duplicates,invalid,failedTicks:worker.failedTicks-before.failedTicks,
        matchesByWorker:worker.counts.map((v,i)=>v-before.counts[i])};
      console.log(JSON.stringify(result));
      save(result,warmup);
      if(distributed&&parts.some(p=>p.stats.maxGapMs>5000))
        throw Error('Issuer paused for over five seconds. Stage excluded from completed results.');
      if(invalid||duplicates||seen.size+tickets.length!==joined.size||tickets.length>=10||
          result.failedTicks||seen.size!==10*(worker.matchesCreated-before.matchesCreated))
        throw Error('Reservation audit failed');
      for(const id of tickets) {
        const response=await fetch(endpoints[0]+'/queue/'+id,{method:'DELETE'});
        if(!response.ok)throw Error('Could not clear unmatched tail');
      }
      offset+=n;
    }
  } finally {for(const s of senders)s.close();}
}
