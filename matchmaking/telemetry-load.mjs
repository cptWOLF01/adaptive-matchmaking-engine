import assert from 'node:assert/strict';
import {setTimeout as sleep} from 'node:timers/promises';

// Repeat two five-player parties per match, across independent API processes.
export async function runLifecycle({endpoints,gameKey,burst,request,sql,schema,status,metrics,phase10}) {
  const rounds=[], n=1000;
  metrics?.phase(n,'create');
  const players=await burst(Array(n),()=>request('/players',null));
  assert.equal(players.stats.failed,0);
  const groups=Array.from({length:n/5},(_,i)=>players.values.slice(i*5,i*5+5).map(p=>({id:p.id,ping:35})));
  for(let round=1;round<=3;round++) {
    metrics?.phase(n,'join');
    const before=await status();
    const joined=await burst(groups,members=>request('/queue',members));
    assert.equal(joined.stats.failed,0);
    const deadline=Date.now()+45000;
    let after=await status();
    while(after.matchesCreated-before.matchesCreated<n/10 && Date.now()<deadline) {
      await sleep(200);
      after=await status();
    }
    assert.equal(after.failedTicks,0);
    const games=sql('select id,snapshot from '+schema+'.games where winner is null').split('\n');
    assert.equal(games.length,n/10);
    const jobs=games.map((row,i)=>{
      const [id,snapshot]=row.split('|');
      const {a,b}=JSON.parse(snapshot);
      const stats={};
      for(const {id:pid} of [...a,...b].flatMap(t=>t.members)) {
        if(pid%10===0) continue;
        const [role,field]=[['DUELIST','duels'],['SUPPORT','assists'],['OBJECTIVE','objectives']][pid%3];
        stats[pid]={role,[field]:{wins:pid%13,attempts:12}};
      }
      return {id,i,body:JSON.stringify(stats)};
    });
    async function submit({id,i,body},retry=false,key=gameKey) {
      const base=endpoints[(i+Number(retry))%endpoints.length];
      const res=await fetch(base+'/matches/'+id+'/telemetry?winner=A',{method:'PUT',body,
        headers:{'Content-Type':'application/json','X-Game-Key':key},signal:AbortSignal.timeout(30000)});
      await res.text();
      if (key===gameKey) assert.equal(res.status,200);
      return res.status;
    }
    assert.equal(await submit(jobs[0],false,'wrong'),403);
    metrics?.phase(n,'telemetry');
    const completed=await burst(jobs,job=>submit(job));
    console.log(completed.stats);
    assert.equal(completed.stats.failed,0);
    const retries=await burst(jobs,job=>submit(job,true));
    assert.equal(retries.stats.failed,0);
    metrics?.phase(n,'audit');
    const count=(table,condition)=>Number(sql('select count(*) from '+schema+'.'+table+' where '+condition));
    assert.equal(count('players','active_game is null and calibration_games='+round),n);
    assert.equal(count('players','perfect_streak='+round),players.values.filter(p=>p.id%10!==0&&p.id%13===12).length);
    if (phase10) assert(count('players','report_risk>0')>0);
    assert.equal(count('party_history','games='+round),groups.length);
    assert.equal(count('games','winner is not null and telemetry is not null'),round*n/10);
    rounds.push({round,players:n,parties:groups.length,games:jobs.length,submit:completed.stats,retry:retries.stats});
  }
  return rounds;
}
