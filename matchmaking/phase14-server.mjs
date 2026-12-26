import {existsSync,readFileSync} from 'node:fs';
import {cluster,gateway,shutdown} from './phase13-services.mjs';
import {plan,prepare,depths,resize,sql} from './phase14-storage.mjs';

const release=process.env.MM_PHASE25==='1';
const ha=process.env.MM_PHASE23==='1';
const [action='serve',file=ha?'phase23.json':'phase14.json',option]=process.argv.slice(2);
if(!['plan','init','status','serve','resize'].includes(action)||process.argv.length>5||
    (action==='resize'?!option:option!==undefined&&(action!=='init'||option!=='--adopt')))
  throw Error('Use plan, init, status or serve with an optional manifest, or resize manifest region/mode.');
const config=JSON.parse(readFileSync(file,'utf8'));
if(ha)config.ha=true;
else if(config.ha)throw Error('Use phase23-server.mjs for HA manifests');
const ranked=process.env.MM_PHASE20==='1';
const rankedKey=ranked?process.env.MM_RANKED_KEY:undefined;
const gameKey=process.env.MM_TELEMETRY_KEY;
const integrity=process.env.MM_PHASE15==='1';
const reviewKey=integrity?process.env.MM_INTEGRITY_KEY:undefined;
if(integrity&&action==='serve'&&(!reviewKey?.trim()||reviewKey===gameKey))
  throw Error('Set MM_INTEGRITY_KEY to a separate review key');
if(action==='serve'&&!gameKey?.trim())throw Error('Set MM_TELEMETRY_KEY first');
if(ranked&&action==='serve'&&(!rankedKey?.trim()||[gameKey,reviewKey].includes(rankedKey)))
  throw Error('Set a separate MM_RANKED_KEY');
if(ha&&action==='serve'&&(!process.env.MM_OPS_KEY?.trim()||[gameKey,rankedKey,reviewKey].includes(process.env.MM_OPS_KEY)))throw Error('Set a distinct MM_OPS_KEY');
if(action==='resize'){
  resize(config,option);
  console.log('Lane layout verified for '+option);
}else if(action==='plan'){
  const {items,shards}=plan(config);
  console.table(items);
  console.table(shards);
}else{
  const items=prepare(config,{init:action==='init',adopt:option==='--adopt'});
  if(ha){
    const ddl=readFileSync(new URL('./src/main/resources/regions.sql',import.meta.url),'utf8');
    if(action==='serve'&&!existsSync(release?'target/engine-phase25.jar':'target/engine-phase23.jar'))throw Error('Build phase23 first');
    for(const {db,schema} of items){
      if(action==='init')sql(db,'begin;set local search_path to '+schema+';\n'+ddl+'\ncommit;');
      if(action==='serve')sql(db,'select probes from '+schema+'.queue_tickets limit 0; select site from '+schema+'.games limit 0;');
    }
  }
  if(ranked){
    const ddl=readFileSync(new URL('./src/main/resources/competition.sql',import.meta.url),'utf8');
    if(!ha&&action==='serve'&&!existsSync('target/engine-phase20.jar'))throw Error('Build phase20 first');
    for(const {db,schema,path} of items.filter(x=>x.path.endsWith('/ranked'))){
      if(action==='init')sql(db,'begin;set local search_path to '+schema+';\n'+ddl+'\ncommit;');
      if(action==='serve'&&sql(db,"select to_regclass('"+schema+".competition_policy') is not null;")!=='t')
        throw Error('Run phase20-server.mjs init for '+path);
    }
  }
  if(integrity&&action==='init'){
    const ddl=readFileSync(new URL('./src/main/resources/integrity.sql',import.meta.url),'utf8');
    for(const {db,schema} of items)sql(db,'begin;set local search_path to '+schema+';\n'+ddl+'\ncommit;');
  }
  if(integrity&&action==='serve'){
    if(!ranked&&!existsSync('target/engine-phase15.jar'))throw Error('Build the phase15 profile first');
    for(const {db,schema} of items)
      if(sql(db,"select to_regclass('"+schema+".integrity_profiles') is not null and to_regclass('"+schema+".integrity_reviews') is not null;")!=='t')
        throw Error('Run phase15-server.mjs init before serving '+schema);
  }
  if(action==='serve')await serve(items);
  else for(const item of items){
    console.log(item.path,item.db,item.redis,item.lanes+' lanes');
    if(action==='status')console.table(depths(item));
  }
}

async function serve(items){
  const groups=[],servers=[],listeners=[],tables=[new Map(),new Map()];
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
    for(const shard of items){
      const {balanced,routes}=await cluster({servers,shard,schema:shard.schema,gameKey,reviewKey,rankedKey:shard.path.endsWith('/ranked')?rankedKey:undefined,
        parallelism:shard.workers/2,supervise:true});
      groups.push({shard,routes});
      balanced.forEach((r,i)=>tables[i].set(shard.path,r));
    }
    if(ha)listeners.push(await (await import('./phase23-monitor.mjs')).monitor(groups,process.env.MM_OPS_KEY,8093));
    const security=release?(await import('./phase24-security.mjs')).guard(process.env):null;
    for(const [i,table] of tables.entries()){
      const g=await gateway(table,8091+i,security);
      listeners.push(g);
      for(const {path} of items)console.log(g.base+path+'/api');
    }
  }catch(e){if(!stopped){await stop();throw e;}}
}




