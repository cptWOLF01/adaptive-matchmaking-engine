import {execFileSync} from 'node:child_process';
import {randomUUID} from 'node:crypto';
import {writeFileSync,mkdirSync,readFileSync,appendFileSync} from 'node:fs';
import {sql} from './phase14-storage.mjs';
import assert from 'node:assert/strict';

const suffix=randomUUID().replaceAll('-','').slice(0,16);
const src='recovery_src_'+suffix,dst='recovery_dst_'+suffix;
const base='target/drill-'+suffix;
mkdirSync(base);
const manifest=base+'/config.json';
const cfg=JSON.parse(readFileSync('phase23.json'));
cfg.shards.length=1;cfg.queues.length=1;
writeFileSync(manifest,JSON.stringify(cfg));
function pg(action,name){
  if(![src,dst].includes(name))throw Error('Invalid temporary name');
  execFileSync('docker',['compose','exec','-T','db',action,'-U','matchmaking',name],{windowsHide:true});
}
function run(...args){
  execFileSync(process.execPath,args,{stdio:'inherit',windowsHide:true});
}
let created=false,restored=false;
try{
  pg('createdb',src);created=true;
  process.env.MM_RECOVERY_DB=src;
  run('phase23-server.mjs','init',manifest);
  sql('db',"set search_path to mm_local_ranked;insert into players default values;");
  run('phase23-recovery.mjs','backup',base+'/copy',manifest);
  run('phase23-recovery.mjs','verify',base+'/copy');
  run('phase23-recovery.mjs','restore',base+'/copy',dst);restored=true;
  process.env.MM_RECOVERY_DB=dst;
  assert.equal(sql('db','select count(*) from mm_local_ranked.players;'),'1');
  appendFileSync(base+'/copy/db.dump','corrupt');
  assert.throws(()=>execFileSync(process.execPath,['phase23-recovery.mjs','verify',base+'/copy'],{stdio:'pipe'}),/checksum mismatch/);
  console.log('Restore, row check and corruption rejection passed');
}finally{
  if(restored)pg('dropdb',dst);
  if(created)pg('dropdb',src);
}
