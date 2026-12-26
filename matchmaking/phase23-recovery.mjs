import {execFileSync} from 'node:child_process';
import {createHash} from 'node:crypto';
import {openSync,closeSync,readSync,mkdirSync,readFileSync,writeFileSync} from 'node:fs';
import {join} from 'node:path';
import {plan,database,sql} from './phase14-storage.mjs';

const [action,folder,arg]=process.argv.slice(2);
if(!folder||!['backup','verify','restore'].includes(action))throw Error('Use backup DIR [manifest], verify DIR or restore DIR recovery_NAME');
const file=name=>join(folder,name);
function digest(name){
  const fd=openSync(file(name),'r'),hash=createHash('sha256'),buffer=Buffer.alloc(65536);
  try{for(let n;(n=readSync(fd,buffer,0,buffer.length,null));)hash.update(buffer.subarray(0,n));}
  finally{closeSync(fd);}
  return hash.digest('hex');
}
function tool(db,cmd,args,mode){
  const fd=mode?openSync(file(db+'.dump'),mode,0o600):null;
  try{
    execFileSync('docker',['compose','--profile','phase14','exec','-T',db,cmd,'-U','matchmaking',...args],
      {windowsHide:true,stdio:[mode==='r'?fd:'ignore',mode==='wx'?fd:'ignore','inherit']});
  }finally{if(fd!==null)closeSync(fd);}
}
const backing=action==='backup';
const config=JSON.parse(readFileSync(backing?arg||'phase23.json':file('manifest.json'),'utf8'));
const {items,shards}=plan({...config,ha:true});
function verifyData(){
  const results={};
  for(const {schema,db,redis,lanes,path} of items){
    const id=sql('db',`select placement from phase14_catalog.placements where namespace='${schema}' and db='${db}'
      and redis='${redis}' and lanes=${lanes} and ready and pending_lanes is null;`);
    if(!/^[a-f0-9-]{36}$/.test(id))throw Error('Invalid directory '+path);
    const ok=sql(db,`set search_path to ${schema};
      select exists(select from phase14_identity where placement='${id}' and lanes=${lanes})
      and (select count(*) from pg_inherits where inhparent='queue_tickets'::regclass)=${lanes}
      and not exists(select id from queue_tickets except select ticket from players where ticket is not null)
      and not exists(select ticket from players where ticket is not null except select id from queue_tickets)
      and not exists(select from players p join games g on g.id=p.active_game where g.finished_at is not null)
      and not exists(select g.id from games g left join players p on p.active_game=g.id
        where g.finished_at is null group by g.id having count(p.id)<>10);`);
    if(ok!=='t')throw Error('Inconsistent data '+path);
    results[schema]=sql(db,`set search_path to ${schema};select json_build_array('${id}',(select count(*) from players),
        (select count(*) from queue_tickets),(select count(*) from games),(select count(*) from integrity_profiles),
        (select count(*) from integrity_reviews)${path.endsWith('/ranked')?',(select count(*) from standings),(select count(*) from ranked_matches)':''});`);
  }
  return results;
}
if(backing){
  mkdirSync(folder,{mode:0o700});
  writeFileSync(file('manifest.json'),JSON.stringify(config,null,2));
  const data=verifyData(),hashes={};
  for(const {db} of shards){
    tool(db,'pg_dump',['-Fc','--no-owner','--no-acl','-d',database()],'wx');
    hashes[db]=digest(db+'.dump');
  }
  if(JSON.stringify(data)!==JSON.stringify(verifyData()))throw Error('Data changed during backup. Stop writers first.');
  writeFileSync(file('index.json'),JSON.stringify({created:new Date(),manifest:digest('manifest.json'),hashes,data},null,2));
  console.log('Backup complete',folder);
}else{
  const index=JSON.parse(readFileSync(file('index.json'),'utf8'));
  if(index.manifest!==digest('manifest.json'))throw Error('Manifest checksum mismatch');
  for(const {db} of shards)if(index.hashes[db]!==digest(db+'.dump'))throw Error('Archive checksum mismatch '+db);
  if(action==='restore'){
    if(!/^recovery_[a-z0-9_]{1,32}$/.test(arg||''))throw Error('Fresh recovery_NAME required');
    for(const {db} of shards)if(sql(db,"select 1 from pg_database where datname='"+arg+"';"))throw Error('Database exists');
    for(const {db} of shards){
      tool(db,'createdb',[arg]);
      tool(db,'pg_restore',['--exit-on-error','--single-transaction','--no-owner','--no-acl','-d',arg],'r');
    }
    process.env.MM_RECOVERY_DB=arg;
    if(JSON.stringify(index.data)!==JSON.stringify(verifyData()))throw Error('Restore data mismatch');
    console.log('Validated recovery database',arg);
  }else console.log('Checksums verified',index.created);
}
