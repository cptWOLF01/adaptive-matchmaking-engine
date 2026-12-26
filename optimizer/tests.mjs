import {test} from 'node:test';
import assert from 'node:assert/strict';
import {choose,update,compare,initial,validate,parse,diagnose} from './policy.mjs';
import {render} from './sandbox.mjs';

function metrics(){
  const quality={balance:48,mae:46,error:6,brier:.25,coverage:85,games:320,wait:2};
  return {CLEAN:{...quality},MIXED:{...quality},small:{ms:.5,p95:1,bytes:100},large:{ms:2,p95:3,bytes:500}};
}
test('a faster but less accurate configuration cannot pass',()=>{
  const proposed=metrics();
  proposed.large.ms=1;
  proposed.MIXED.balance=80;
  proposed.CLEAN.mae+=.01;
  assert.ok(compare(metrics(),proposed).reward<0);
});
test('real improvement must pass all objectives',()=>{
  const b=metrics();b.MIXED.balance=55;
  assert.ok(compare(metrics(),b).pass);
  b.MIXED.games--;
  assert.equal(compare(metrics(),b).pass,false);
  b.MIXED.games++;b.large.p95=6;
  assert.equal(compare(metrics(),b).pass,false);
  b.large.ms=NaN;
  assert.throws(()=>compare(metrics(),b));
});
test('invalid inputs and missing test results are rejected',()=>{
  assert.throws(()=>validate({...initial,noise:Infinity}));
  assert.throws(()=>validate({...initial,tests:false}));
  assert.throws(()=>render('../agent.mjs',initial));
  assert.throws(()=>parse('PASS',[1]));
  assert.throws(()=>parse('',[1]));
  assert.ok(render('engine/Competitive.java',{...initial,latency:.7}).includes('-.7*')||
    render('engine/Competitive.java',{...initial,latency:.7}).includes('-0.7*'));
});
test('rewards change decisions within a context and allow recovery after losses',()=>{
  const context=diagnose(metrics()).context;
  const greedy=n=>n===100?99:0;
  const first=choose(initial,context,{},greedy);
  let table=update({},context,first.action,-2);
  const second=choose(initial,context,table,greedy);
  assert.notEqual(first.action,second.action);
  table=update(table,context,second.action,3);
  assert.equal(choose(initial,context,table,greedy).mode,'exploit');
  assert.equal(choose(initial,context,table,greedy).action,second.action);
  assert.notEqual(choose(initial,context,table,()=>0).action,second.action);
  table=update(table,context,second.action,-9);
  assert.equal(table[context+'/'+second.action].q,-3);
  assert.notEqual(choose(initial,context,table,greedy).action,second.action);
  assert.equal(choose(initial,'other',table,greedy).action,first.action);
});
test('policy learns a known optimum on a deterministic synthetic reward surface',()=>{
  let table={},early=0,late=0,seed=4001;
  const rng=n=>{seed=(Math.imul(1664525,seed)+1013904223)>>>0;return Math.floor(seed/4294967296*n);};
  for(let i=0;i<100;i++){
    const a=choose(initial,'rating',table,rng);
    const reward=a.action==='exposure+'?1:-1;
    table=update(table,'rating',a.action,reward);
    if(i<10)early+=reward;
    if(i>=90)late+=reward;
  }
  console.log({early,late});
  assert.ok(late>early);
});
