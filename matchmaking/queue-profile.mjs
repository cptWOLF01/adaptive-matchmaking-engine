import {execFileSync} from 'node:child_process';
import {writeFileSync} from 'node:fs';
// Temporary tables only. Equal player population, queue order, sample and batch size.
const sql=`
begin;
create temporary table players(id int primary key,ticket uuid,joined bigint,ping int,rating float8,uncertainty float8,evidence float8,calibration_games int,active_game uuid);
insert into players select i,case when i<=100000 then gen_random_uuid() end,i,30,1500,260,0,0,null from generate_series(1,500000) i;
create index on players(ticket) where ticket is not null;
create temporary table q as select ticket id,joined,0::bigint attempted from players where ticket is not null;
create unique index on q(id);
create index on q(attempted,joined,id);
create temporary table cached as select ticket id,joined,0::bigint attempted,id solo_id,ping,rating,uncertainty,evidence,calibration_games from players where ticket is not null;
create unique index on cached(id);
create index on cached(attempted,joined,id);
analyze players;analyze q;analyze cached;
`;
const original='with pool as materialized (select id from q order by attempted,joined,id limit 1000 for update skip locked) select p.* from pool join players p on p.ticket=pool.id order by p.joined,p.ticket,p.id';
const optimized='select id,joined,solo_id,ping,rating,uncertainty,evidence,calibration_games from cached order by attempted,joined,id limit 1000 for update skip locked';
const tests=Array.from({length:7},(_,i)=>i%2?[optimized,original]:[original,optimized]).flat();
const query=sql+tests.map(q=>'explain (analyze,buffers,format json) '+q+';').join('\n')+'rollback;';
const raw=execFileSync('docker',['compose','exec','-T','db','psql','-X','-qAt','-v','ON_ERROR_STOP=1','-U','matchmaking'],{input:query,encoding:'utf8'});
const samples=JSON.parse('['+raw.trim().replace(/\]\s*\[\s*\{/g,'],[{')+']').map(([row],i)=>({query:tests[i]===original?'original':'cached',ms:row['Execution Time'],rows:row.Plan['Actual Rows'],blocks:row.Plan['Local Hit Blocks']+row.Plan['Local Read Blocks']}));
writeFileSync(process.argv.includes('--tuned')?'benchmarks/tuned-queue-profile.json':'benchmarks/queue-profile.json',JSON.stringify(samples,null,2));
console.table(samples);
