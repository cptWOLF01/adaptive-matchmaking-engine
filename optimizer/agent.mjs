import {DatabaseSync} from 'node:sqlite';
import {join} from 'node:path';
import {mkdirSync,writeFileSync} from 'node:fs';
import {randomInt} from 'node:crypto';
import {setTimeout as sleep} from 'node:timers/promises';
import {initial,diagnose,choose,compare,update} from './policy.mjs';
import {sandbox,fingerprint,root,exportSources} from './sandbox.mjs';

const [command='status',arg,confirmation]=process.argv.slice(2);
const folder=join(root,'state');
mkdirSync(folder,{recursive:true});
const db=new DatabaseSync(join(folder,'learning.sqlite'));
db.exec(`PRAGMA busy_timeout=2000;
CREATE TABLE IF NOT EXISTS memory(id INTEGER PRIMARY KEY CHECK(id=1), fingerprint TEXT, state TEXT);
CREATE TABLE IF NOT EXISTS episodes(id INTEGER PRIMARY KEY, record TEXT NOT NULL);
CREATE TRIGGER IF NOT EXISTS immutable_update BEFORE UPDATE ON episodes BEGIN SELECT RAISE(ABORT,'immutable'); END;
CREATE TRIGGER IF NOT EXISTS immutable_delete BEFORE DELETE ON episodes BEGIN SELECT RAISE(ABORT,'immutable'); END;`);
const hash=fingerprint();
db.prepare('INSERT OR IGNORE INTO memory VALUES(1,?,?)').run(hash,JSON.stringify({steps:0,best:initial,version:0,policy:{},reward:0}));
function load(){
  const row=db.prepare('SELECT * FROM memory').get();
  if(row.fingerprint!==hash||fingerprint()!==hash)throw Error('Frozen engine or evaluator changed. Preserve this history and use a fresh workspace.');
  return JSON.parse(row.state);
}
function finish(state,event){
  const next=update(state.policy,event.context,event.action,event.reward);
  event.learned=next[event.context+'/'+event.action];
  event.finished=new Date().toISOString();
  const promoted=event.decision==='retained';
  const memory={steps:event.id,best:promoted?event.proposal:state.best,version:promoted?event.id:state.version,
    policy:next,reward:state.reward+event.reward};
  db.prepare('INSERT INTO episodes VALUES(?,?)').run(event.id,JSON.stringify(event));
  db.prepare('UPDATE memory SET state=?').run(JSON.stringify(memory));
  db.exec('COMMIT');
  console.log(JSON.stringify({id:event.id,context:event.context,action:event.action,mode:event.mode,
    decision:event.decision,reward:event.reward,policy:event.learned,best:memory.version,
    reasons:event.error??event.validation?.comparison.reasons??event.training?.comparison.reasons}));
}
function cycle(){
  db.exec('BEGIN IMMEDIATE');
  const state=load();
  const id=state.steps+1;
  const event={id,started:new Date().toISOString(),parent:state.version,incumbent:state.best,
    context:'system',action:'baseline',mode:'observe',fingerprint:hash};
  let box;
  try{
    box=sandbox();
    // Non-overlapping ranges for every episode. Validation seeds are drawn after training.
    const offset=100000+id*100000;
    const seeds=Array.from({length:3},(_,i)=>offset+i*10000+randomInt(10000));
    const base=box.run(state.best,seeds);
    event.training={seeds,base};
    const observation=diagnose(base.metrics);
    const choice=choose(state.best,observation.context,state.policy);
    Object.assign(event,{...observation,action:choice.action,mode:choice.mode,
      previousQ:choice.q,previousVisits:choice.n,proposal:choice.config});
    const candidate=box.run(choice.config,seeds);
    const training=compare(base.metrics,candidate.metrics);
    Object.assign(event.training,{candidate,comparison:training});
    event.reward=training.reward;
    event.decision='rolled back';
    if(training.pass){
      const fresh=Array.from({length:6},(_,i)=>offset+40000+i*10000+randomInt(10000));
      event.validation={seeds:fresh};
      // Reverse the execution order to reduce warm-up bias.
      const trial=box.run(choice.config,fresh);
      event.validation.candidate=trial;
      const control=box.run(state.best,fresh);
      event.validation.base=control;
      const check=compare(control.metrics,trial.metrics);
      event.validation.comparison=check;
      const reference=state.version?box.run(initial,fresh):control;
      const original=compare(reference.metrics,trial.metrics);
      event.validation.original=original;
      if(state.version)event.validation.reference=reference;
      if(check.pass&&original.pass){
        event.decision='retained';
        event.reward=Math.min(training.reward,check.reward,original.reward);
      }else{
        // Holdout magnitudes never guide the policy.
        event.reward=-2;
      }
    }
    if(fingerprint()!==hash)throw Error('Workspace changed');
  }catch(e){
    event.decision='failed';event.reward=-10;
    event.error=String(e.message).slice(0,1500);
  }finally{box?.cleanup();}
  finish(state,event);
  return event.decision;
}
function history(id){
  const row=db.prepare('SELECT record FROM episodes WHERE id=?').get(id);
  if(!row)throw Error('No such episode');
  return JSON.parse(row.record);
}
try{
  if(command==='status')console.log(JSON.stringify(load(),null,2));
  else if(command==='history'){
    if(arg)console.log(JSON.stringify(history(Number(arg)),null,2));
    else for(const r of db.prepare('SELECT record FROM episodes ORDER BY id').iterate())console.log(r.record);
  }else if(command==='review'){
    db.exec('BEGIN IMMEDIATE');
    const current=load();
    if(!current.version||Number(arg)!==current.version||confirmation!=='--approve-review-export')
      throw Error('Explicit approval and current retained version required');
    const proof=history(current.version);
    if(proof.decision!=='retained'||!proof.validation.comparison.pass||!proof.validation.original.pass||
        JSON.stringify(current.best)!==JSON.stringify(proof.proposal))throw Error('Unverified version');
    const dir=join(folder,'review-'+current.version);
    exportSources(dir,current.best);
    writeFileSync(join(dir,'evidence.json'),JSON.stringify(proof,null,2));
    console.log('Review files only. No deployment performed.',dir);
    db.exec('COMMIT');
  }else if(command==='run'||command==='watch'){
    const limit=command==='watch'?Infinity:Number(arg??1);
    if(command==='run'&&(!Number.isInteger(limit)||limit<1||limit>100))throw Error('Use run 1..100');
    let stopped=false;
    const stop=new AbortController();
    process.once('SIGINT',()=>{stopped=true;stop.abort();});
    for(let i=0;i<limit&&!stopped;i++){
      if(cycle()==='failed'){process.exitCode=1;break;}
      if(i+1<limit)await sleep(command==='watch'?60000:20,null,{signal:stop.signal}).catch(()=>{});
    }
  }else throw Error('Use status, history [ID], run [count], watch or review ID --approve-review-export');
}finally{db.close();}
