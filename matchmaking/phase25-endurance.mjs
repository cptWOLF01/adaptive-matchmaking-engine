import {setTimeout as wait} from 'node:timers/promises';
import {appendFileSync,writeFileSync} from 'node:fs';
import {randomUUID} from 'node:crypto';
import assert from 'node:assert/strict';

const minutes=Number(process.argv[3]||30);
if(process.argv[2]!=='--run-isolated-soak'||!Number.isInteger(minutes)||minutes<1||minutes>1440)
  throw Error('Requires --run-isolated-soak and 1-1440 minutes on the dedicated /soak/ranked deployment');
for(const name of ['MM_BACKEND_KEY','MM_TELEMETRY_KEY','MM_OPS_KEY'])if(!process.env[name])throw Error('Missing '+name);
const partition='/soak/ranked',file='target/endurance-'+randomUUID()+'.jsonl';
const report=row=>appendFileSync(file,JSON.stringify({time:new Date(),...row})+'\n');
const gauges=async()=>{
  const r=await fetch('http://127.0.0.1:8093/metrics',{headers:{'x-ops-key':process.env.MM_OPS_KEY},signal:AbortSignal.timeout(5000)});
  assert.equal(r.status,200);
  const groups=await r.json();
  assert.equal(groups.length,1);
  const last=groups[0].at(-1);
  assert.equal(last.path,partition);
  assert.ok(Date.now()-last.at<20000&&last.metrics&&last.alerts.length===0,'Missing, stale or unhealthy metrics');
  return last;
};
const start=await gauges();
assert.equal(start.metrics.tickets+start.metrics.active,0,'Require an idle test partition');
writeFileSync(file,'',{flag:'wx'});
console.log('Writing',file);
let rounds=0,requests=0,stop=false;
process.once('SIGINT',()=>{stop=true;});
async function api(path,method='GET',data){
  const headers=method==='PUT'?{'x-game-key':process.env.MM_TELEMETRY_KEY}:{'x-backend-key':process.env.MM_BACKEND_KEY};
  if(data)headers['content-type']='application/json';
  const r=await fetch('http://127.0.0.1:'+(8091+requests++%2)+partition+'/api/'+path,
    {method,headers,body:JSON.stringify(data),signal:AbortSignal.timeout(10000)});
  if(!r.ok)throw Error(method+' '+path+' returned '+r.status);
  return r.json();
}
try{
  const ids=[];
  for(let i=0;i<10;i++)ids.push((await api('players','POST')).id);
  const end=Date.now()+minutes*60000;
  while(!stop&&Date.now()<end){
    const began=Date.now();
    for(let i=0;i<10;i+=5)await api('queue/regions','POST',ids.slice(i,i+5).map(id=>({id,latency:{east:40,west:50}})));
    let game;
    do{
      await wait(500);
      game=(await api('players/'+ids[0])).activeGame;
      if(Date.now()-began>60000)throw Error('Reservation timeout');
    }while(!game);
    const location=await api('matches/'+game+'/location');
    assert.equal(location.site,'east');
    const match=await api('matches/'+game);
    const roster=[...match.teams.a,...match.teams.b].flatMap(p=>p.members.map(m=>m.id));
    assert.deepEqual(roster.sort((a,b)=>a-b),ids);
    const left=match.teams.a.some(p=>p.members.some(m=>m.id===ids[0]));
    const winner=left===(rounds%2===0)?'A':'B';
    const result=await api('matches/'+game+'/telemetry?winner='+winner,'PUT',{});
    assert.equal(result.winner,winner);
    const player=await api('ranked/players/'+ids[0]+'?season=1');
    assert.equal(player.games,++rounds);
    const health=await gauges();
    assert.equal(health.failures,start.failures);
    report({game,rounds,requests,elapsedMs:Date.now()-began,health});
    await wait(5000);
  }
  report({status:stop?'interrupted':'passed',rounds,requests});
  if(stop)process.exitCode=2;
}catch(error){report({status:'failed',rounds,requests,error:error.message});throw error;}
