// Compare identical admission batches on disposable PostgreSQL tables.
import {execFileSync} from 'node:child_process';
import {readFileSync,writeFileSync} from 'node:fs';
import assert from 'node:assert/strict';
const source=readFileSync('src/main/java/mm/api/SoloAdmission.java','utf8');
const statement=source.split('db.query("""')[1].split('"""')[0];
assert(statement.includes('p.ctid=i.location'));
const original=`with input as materialized (
  select * from unnest(?::int[],?::int[],?::uuid[]) as i(id,ping,ticket)
), available as materialized (
  select i.* from input i join players p using(id)
  where p.ticket is null and p.active_game is null order by p.id for update of p
), assigned as (
  update players p set ticket=i.ticket, ping=i.ping, joined=?
  from available i where p.id=i.id and p.ticket is null and p.active_game is null
  returning p.id,p.ticket,p.rating,p.uncertainty,p.ping,p.joined,p.evidence,p.calibration_games
), tickets as (
  insert into queue_tickets(id,joined,attempted,solo_id,ping,rating,uncertainty,evidence,calibration_games)
  select ticket,joined,0,id,ping,rating,uncertainty,evidence,calibration_games from assigned
)
select p.id,a.ticket,a.rating,a.uncertainty,a.ping,a.evidence,a.calibration_games
from input i join players p using(id) left join assigned a using(id)`;
let sql=`begin;
create temporary table players(id int primary key,ticket uuid,joined bigint,ping int,rating float8,uncertainty float8,evidence float8,calibration_games int,active_game uuid);
insert into players select i,null,null,null,1500,260,0,0,null from generate_series(1,500000) i;
create index on players(ticket) where ticket is not null;
create index on players(active_game) where active_game is not null;
create temporary table queue_tickets(id uuid primary key,joined bigint,attempted bigint,solo_id int,ping int,rating float8,uncertainty float8,evidence float8,calibration_games int);
create index on queue_tickets(attempted,joined,id);
analyze players;analyze queue_tickets;
set local enable_seqscan=off;set local enable_mergejoin=off;set local jit=off;
`;
const runs=[];
for(const size of [8,50,128]){
  for(let i=0;i<12;i++){
    const ids=Array.from({length:size},(_,j)=>1+(i*3217+j*3571)%500000);
    for(const version of i%2?['new','old']:['old','new']){
      const params=["'{"+ids.join(',')+"}'","'{"+ids.map(()=>35).join(',')+"}'",
        "'{"+ids.map(id=>'00000000-0000-0000-0000-'+String(id).padStart(12,'0')).join(',')+"}'","1000000"];
      const text=(version==='new'?statement:original).replaceAll('?',()=>params.shift());
      sql+='savepoint trial;explain (analyze,buffers,format json) '+text+';rollback to trial;release trial;\n';
      runs.push({size,version,trial:i});
    }
  }
}
const raw=execFileSync('docker',['compose','exec','-T','db','psql','-X','-qAt','-v','ON_ERROR_STOP=1','-U','matchmaking'],{input:sql+'rollback;',encoding:'utf8',maxBuffer:16*1024*1024});
const samples=JSON.parse('['+raw.trim().replace(/\]\s*\[\s*\{/g,'],[{')+']').map(([row],i)=>{
  const p=row.Plan;
  assert.equal(p['Actual Rows'],runs[i].size);
  return {...runs[i],ms:row['Execution Time'],blocks:p['Local Hit Blocks']+p['Local Read Blocks']};
});
assert.equal(samples.length,runs.length);
writeFileSync('benchmarks/tuned-admission-profile.json',JSON.stringify(samples,null,2));
