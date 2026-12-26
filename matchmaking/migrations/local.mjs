import {execFileSync} from 'node:child_process';
import {readFileSync,writeFileSync,mkdirSync} from 'node:fs';
import {randomUUID,createHash} from 'node:crypto';
const mode=process.argv[2],base='../work/legacy-public-verified';
const docker=(args,input)=>execFileSync('docker',['compose','-p','matchmaking','exec','-T','db',...args],
  {input,maxBuffer:32*1024*1024,windowsHide:true});
const sql=(db,input)=>docker(['psql','-X','-qAt','-v','ON_ERROR_STOP=1','-U','matchmaking','-d',db],input).toString().trim();
const digest=data=>createHash('sha256').update(data).digest('hex');
const db='matchmaking';
const migration=readFileSync('migrations/legacy-public.sql','utf8').replace(
  '\\ir ../src/main/resources/schema.sql',()=>readFileSync('src/main/resources/schema.sql','utf8'));
const dump=()=>docker(['pg_dump','-U','matchmaking','-Fc','-n','public',db]);
const fingerprint=name=>sql(name,`
select count(*),md5(string_agg(row_to_json(p)::text,',' order by id)) from
(select id,rating,uncertainty,ticket,joined,ping,active_game,evidence,calibration_games from public.players)p;
select count(*),md5(string_agg(row_to_json(g)::text,',' order by id)) from
(select id,snapshot,created_at,winner,finished_at from public.games)g;
select count(*) from public.queue_tickets;
select count(*) from public.mm_lock;`);
if(mode==='rehearse'){
  mkdirSync(base,{recursive:true});
  const data=dump(),copy='rehearsal_'+randomUUID().replaceAll('-','');
  writeFileSync(base+'/public.dump',data,{flag:'wx',mode:0o600});
  docker(['createdb','-U','matchmaking','-T','template0',copy]);
  try{
    // A schema-specific dump recreates public. Only remove the empty default in the new database.
    sql(copy,'DROP SCHEMA public RESTRICT;');
    docker(['pg_restore','--exit-on-error','-U','matchmaking','-d',copy],readFileSync(base+'/public.dump'));
    const before=fingerprint(copy);
    if(before!==fingerprint(db))throw Error('Backup mismatch');
    for(let i=0;i<2;i++){
      console.log(sql(copy,migration));
      if(before!==fingerprint(copy))throw Error('Data mismatch');
    }
    console.log(sql(copy,`begin;
      insert into public.queue_tickets(id,joined,attempted,solo_id,ping,rating,uncertainty,evidence,calibration_games)
      values(gen_random_uuid(),1,0,1,30,1500,60,0,0);
      select solo_id,ping,rating,uncertainty,evidence,calibration_games from public.queue_tickets
      order by attempted,joined,id limit 100 for update skip locked;
      rollback;`));
    writeFileSync(base+'/verified.json',JSON.stringify({before,backup:digest(data),migration:digest(migration)}));
    console.log('Rehearsal passed',digest(data));
  }finally{docker(['dropdb','-U','matchmaking',copy]);}
}else if(mode==='apply'){
  const ref=JSON.parse(readFileSync(base+'/verified.json'));
  if(ref.backup!==digest(readFileSync(base+'/public.dump'))||ref.migration!==digest(migration)
     ||ref.before!==fingerprint(db))throw Error('Rehearsal no longer matches');
  console.log(sql(db,migration));
  if(ref.before!==fingerprint(db))throw Error('Post-commit data changed');
  console.log('Data verified',sql(db,'select count(*) from public.players where perfect_streak=0 and report_risk=0; select count(*) from public.games where telemetry is null;'));
}else throw Error('Use rehearse or apply');

