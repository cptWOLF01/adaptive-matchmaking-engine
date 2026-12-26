// Local deployment with persistent, explicitly configured partitions.
import {execFileSync} from 'node:child_process';
import {cluster,gateway,partition,shutdown} from './phase13-services.mjs';

const gameKey=process.env.MM_TELEMETRY_KEY;
if(!gameKey?.trim())throw Error('Set MM_TELEMETRY_KEY before starting results processing');
const workers=Number(process.env.MM_WORKERS||4);
if(![2,4,8,16].includes(workers))throw Error('Use 2, 4, 8 or 16 workers per partition');
const names=process.argv.length>2?process.argv.slice(2):['local/ranked'];
const partitions=names.map(name=>{
  const parts=name.split('/');
  if(parts.length!==2)throw Error('Expected region/mode');
  return partition(...parts);
});
if(new Set(partitions.map(p=>p.schema)).size!==partitions.length)throw Error('Duplicate region/mode');
const servers=[],listeners=[],tables=[new Map(),new Map()];
let stopped=false;
async function stop(){
  if(stopped)return;
  stopped=true;
  for(const g of listeners)g.close();
  await shutdown(servers);
}
process.once('SIGINT',stop);
process.once('SIGTERM',stop);
try{
  const query=statement=>execFileSync('docker',['compose','exec','-T','db','psql','-X','-qAt','-v','ON_ERROR_STOP=1','-U','matchmaking','-c',statement],{encoding:'utf8',windowsHide:true}).trim();
  const catalog=query("select to_regclass('phase14_catalog.placements') is not null")==='t';
  for(const {schema,path} of partitions){
    if(catalog&&query("select exists(select 1 from phase14_catalog.placements where namespace='"+schema+"')")==='t')
      throw Error('Use phase14-server.mjs for the registered partition '+path);
    query('create schema if not exists '+schema);
    const {balanced}=await cluster({servers,schema,gameKey,parallelism:workers/2,supervise:true});
    balanced.forEach((r,i)=>tables[i].set(path,r));
  }
  for(const [i,table] of tables.entries()){
    const g=await gateway(table,8091+i);
    listeners.push(g);
    for(const {path} of partitions)console.log(g.base+path+'/api');
  }
}catch(e){if(!stopped){await stop();throw e;}}
