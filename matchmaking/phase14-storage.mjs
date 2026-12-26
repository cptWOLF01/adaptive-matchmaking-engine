import {execFileSync} from 'node:child_process';
import {readFileSync} from 'node:fs';
import {randomUUID} from 'node:crypto';
import {partition} from './phase13-services.mjs';

const label=/^[a-z][a-z0-9_]{0,39}$/;
const sizes=[2,4,8,16];
function identifier(value){
  if(typeof value!=='string'||!label.test(value))throw Error('Invalid service or catalog name');
  return value;
}
export function plan({shards,queues,ha=false}){
  if(!Array.isArray(shards)||!Array.isArray(queues)||!queues.length)throw Error('Missing shards or queues');
  const byDb=new Map(),paths=new Set();
  for(const {db,redis,connectionBudget} of shards){
    identifier(db);identifier(redis);
    if(byDb.has(db))throw Error('Duplicate database '+db);
    if(!Number.isSafeInteger(connectionBudget)||connectionBudget<=0)throw Error('Invalid connection budget');
    byDb.set(db,{db,redis,connectionBudget,used:0});
  }
  if(!byDb.has('db'))throw Error('The directory requires the primary db service');
  const items=queues.map(({region,mode,db,workers,lanes,sites=[region]})=>{
    if(ha&&(!Array.isArray(sites)||sites.length<1||sites.length>8||new Set(sites).size!==sites.length||
        sites.some(x=>typeof x!=='string'||!(/^[a-z][a-z0-9-]{0,23}$/).test(x))))throw Error('Invalid game sites');
    const p=partition(region,mode),shard=byDb.get(db);
    if(!shard)throw Error('Unknown database for '+p.path);
    if(paths.has(p.path))throw Error('Duplicate route '+p.path);
    paths.add(p.path);
    if(!sizes.includes(workers)||!sizes.includes(lanes))throw Error('Invalid workers or lanes for '+p.path);
    // Two admission pools, a results pool and two worker pools.
    const connections=2*8+(ha?20:10)+2*(workers/2+2);
    shard.used+=connections;
    if(shard.used>shard.connectionBudget)throw Error('Connection budget exceeded on '+db);
    return {...p,db,redis:shard.redis,lanes,workers,connections,...(ha?{ha:true,sites}:{} )};
  });
  return {items,shards:[...byDb.values()]};
}

function compose(args,input){
  return execFileSync('docker',['compose','--profile','phase14',...args],{
    input,encoding:'utf8',windowsHide:true,timeout:60000,stdio:['pipe','pipe','pipe']
  }).trim();
}
export function database(){
  const name=process.env.MM_RECOVERY_DB||'matchmaking';
  if(name!=='matchmaking'&&!/^recovery_[a-z0-9_]{1,32}$/.test(name))throw Error('Invalid recovery database');
  return name;
}
export function sql(db,text){
  return compose(['exec','-T',identifier(db),'psql','-X','-qAt','-v','ON_ERROR_STOP=1','-U','matchmaking','-d',database()],
    'set client_min_messages=warning;\n'+text+'\n');
}
function port(service,internal){
  const address=compose(['port',service,String(internal)]);
  const m=/^127\.0\.0\.1:(\d+)$/.exec(address);
  if(!m)throw Error('Expected a loopback port for '+service);
  return Number(m[1]);
}
function laneDDL(lanes){
  return Array.from({length:lanes},(_,i)=>
    'create table queue_lane_'+i+' partition of queue_tickets for values with (modulus '+lanes+', remainder '+i+');').join('\n');
}

function offline(schema){
  return `do $offline$
    begin
      if exists(select 1 from pg_stat_activity where application_name='${schema}' and pid<>pg_backend_pid())
      then raise exception 'Stop the services for ${schema} before maintenance'; end if;
    end $offline$;`;
}

// Only called for a new partition or an explicit offline adoption. The
// catalog reservation precedes this transaction, so retries use the same ID.
function install(item,placement,legacy){
  const {schema,db,lanes}=item;
  const bootstrap=readFileSync(new URL('./src/main/resources/schema.sql',import.meta.url),'utf8');
  sql(db,`
    begin;
    set local lock_timeout='3s';
    ${legacy?'':'create schema '+schema+';'}
    set local search_path to ${schema};
    ${legacy?offline(schema)+'lock table players,queue_tickets,games in access exclusive mode;':''}
    ${bootstrap}
    alter table queue_tickets rename to queue_before_phase14;
    alter index queue_ticket_id rename to before14_ticket_id;
    alter index queue_ticket_order rename to before14_ticket_order;
    create table queue_tickets (like queue_before_phase14 including defaults) partition by hash(id);
    ${laneDDL(lanes)}
    create unique index queue_ticket_id on queue_tickets(id);
    create index queue_ticket_order on queue_tickets(attempted,joined,id);
    insert into queue_tickets select * from queue_before_phase14;
    do $check$
    begin
      if (select count(*) from queue_before_phase14) <> (select count(*) from queue_tickets)
         or exists(select id from queue_tickets except select ticket from players where ticket is not null)
         or exists(select ticket from players where ticket is not null except select id from queue_tickets)
      then raise exception 'Ticket migration inconsistent'; end if;
    end $check$;
    ${legacy?'':'drop table queue_before_phase14;'}
    create table phase14_identity(placement uuid primary key,lanes integer not null);
    insert into phase14_identity values ('${placement}',${lanes});
    commit;`);
}

export function prepare(config,{init=false,adopt=false,catalog='phase14_catalog'}={}){
  const {items,shards}=plan(config);
  identifier(catalog);
  const ports=new Map();
  for(const s of shards){
    const usable=Number(sql(s.db,"select current_setting('max_connections')::int-current_setting('superuser_reserved_connections')::int-current_setting('reserved_connections')::int;"));
    if(s.used+2>usable)throw Error('Insufficient available PostgreSQL connections on '+s.db);
    ports.set(s.db,{dbPort:port(s.db,5432),redisPort:port(s.redis,6379)});
  }
  if(init)sql('db',`create schema if not exists ${catalog};
      create table if not exists ${catalog}.placements(
        namespace text primary key,db text not null,redis text not null,
        lanes int not null,placement uuid unique not null,ready boolean not null default false);
      alter table ${catalog}.placements add column if not exists pending_lanes int;`);
  if(sql('db',`select to_regclass('${catalog}.placements') is not null;`)!=='t')
    throw Error('Initialize the shard directory before serving');
  for(const item of items){
    const {schema,db,redis,lanes}=item;
    const entry=()=>JSON.parse(sql('db',`select row_to_json(p) from ${catalog}.placements p where namespace='${schema}';`)||'null');
    let row=entry();
    if(!row&&!init)throw Error('Unregistered route '+item.path);
    for(const s of shards)if(s.db!==db&&sql(s.db,`select to_regnamespace('${schema}') is not null;`)==='t')
      throw Error('Refusing duplicate placement of '+schema+' on '+db);
    const exists=sql(db,`select to_regnamespace('${schema}') is not null;`)==='t';
    const identified=exists&&sql(db,`select to_regclass('${schema}.phase14_identity') is not null;`)==='t';
    if(!row){
      if(identified)throw Error('Unregistered existing Phase 14 data for '+schema);
      if(exists&&!adopt)throw Error('Existing queue needs explicit offline adoption: '+schema);
      sql('db',`insert into ${catalog}.placements(namespace,db,redis,lanes,placement)
        values ('${schema}','${db}','${redis}',${lanes},'${randomUUID()}') on conflict do nothing;`);
      row=entry();
    }
    if(row.pending_lanes!=null)throw Error('Finish the pending lane resize for '+schema);
    if(row.db!==db||row.redis!==redis||row.lanes!==lanes)
      throw Error('Placement change requires offline migration: '+schema);
    if(!row.ready&&!init)throw Error('Incomplete provisioning for '+schema);
    if(!identified){
      if(row.ready)throw Error('Missing previously registered storage: '+schema);
      if(exists&&!adopt)throw Error('Offline adoption required for '+schema);
      install(item,row.placement,exists);
    }
    const ok=sql(db,`select (select count(*) from ${schema}.phase14_identity where
      placement='${row.placement}' and lanes=${lanes})=1 and
      (select count(*) from pg_inherits where inhparent='${schema}.queue_tickets'::regclass)=${lanes};`);
    if(ok!=='t')throw Error('Physical placement mismatch: '+schema);
    if(!row.ready)sql('db',`update ${catalog}.placements set ready=true where placement='${row.placement}';`);
    Object.assign(item,ports.get(db),{placement:row.placement,database:database()});
  }
  return items;
}

/** Offline hash redistribution. A pending directory entry blocks serving a
 * mixed layout. Repeating the command repairs an interrupted finalization. */
export function resize(config,route,catalog='phase14_catalog'){
  identifier(catalog);
  const item=plan(config).items.find(x=>x.path==='/'+route);
  if(!item)throw Error('Specify a configured region/mode for resize');
  const {db,redis,schema,lanes}=item;
  const directory=catalog+'.placements';
  const row=JSON.parse(sql('db',`select row_to_json(p) from ${directory} p where namespace='${schema}';`)||'null');
  if(!row?.ready||row.db!==db||row.redis!==redis||!sizes.includes(row.lanes))
    throw Error('Resize requires the registered database and Redis pair');
  if(row.pending_lanes!=null&&row.pending_lanes!==lanes)throw Error('A different resize is in progress');
  const actual=Number(sql(db,`${offline(schema)}
      select lanes from ${schema}.phase14_identity where placement='${row.placement}';`));
  if(actual!==row.lanes&&!(actual===lanes&&row.pending_lanes===lanes))
    throw Error('Unexpected layout or placement identity');
  if(row.lanes===lanes&&row.pending_lanes==null)return;
  const previous=row.lanes;
  const guard=`placement='${row.placement}' and lanes=${previous}`;
  const reserved=sql('db',`update ${directory} set pending_lanes=${lanes}
      where ${guard} and (pending_lanes is null or pending_lanes=${lanes}) returning 1;`);
  if(reserved!=='1')throw Error('The directory changed during resize');
  if(actual!==lanes){
    const old=Array.from({length:previous},(_,i)=>i);
    const detach=old.map(i=>`alter table queue_tickets detach partition queue_lane_${i};
        alter table queue_lane_${i} rename to migrating_lane_${i};`).join('\n');
    const source=old.map(i=>'select * from migrating_lane_'+i).join(' union all ');
    sql(db,`begin;
      set local lock_timeout='3s';
      set local search_path to ${schema};
      lock table queue_tickets,phase14_identity in access exclusive mode;
      ${offline(schema)}
      do $layout$ begin
        if not exists(select 1 from phase14_identity where ${guard})
          or (select count(*) from pg_inherits where inhparent='queue_tickets'::regclass)<>${previous}
        then raise exception 'Unexpected source layout'; end if;
      end $layout$;
      ${detach}
      ${laneDDL(lanes)}
      insert into queue_tickets ${source};
      do $verify$ begin
        if (select count(*) from queue_tickets)<>(select count(*) from (${source}) original)
        then raise exception 'Incomplete lane copy'; end if;
      end $verify$;
      update phase14_identity set lanes=${lanes} where ${guard};
      drop table ${old.map(i=>'migrating_lane_'+i).join(',')} restrict;
      commit;`);
  }
  const changed=sql('db',`update ${directory} set lanes=${lanes},pending_lanes=null
      where ${guard} and pending_lanes=${lanes} returning 1;`);
  if(changed!=='1')throw Error('Unable to finalize the lane directory');
}

export function depths(item){
  const {db,schema}=item;
  identifier(schema);
  return JSON.parse(sql(db,`select json_agg(r order by r.lane) from (
    select c.relname as lane,count(t.id) as tickets,
      greatest(0,extract(epoch from now())::bigint*1000-min(t.joined)) as oldest_ms
    from pg_inherits i join pg_class c on c.oid=i.inhrelid
    left join ${schema}.queue_tickets t on t.tableoid=c.oid
    where i.inhparent='${schema}.queue_tickets'::regclass group by c.relname) r;`));
}


