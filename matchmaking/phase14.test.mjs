import {test} from 'node:test';
import assert from 'node:assert/strict';
import {plan} from './phase14-storage.mjs';
import {readFileSync} from 'node:fs';
const config=()=>JSON.parse(readFileSync('phase14.json'));

test('both routes retain their original paths and have independent budgets',()=>{
  const {items,shards}=plan(config());
  assert.deepEqual(items.map(p=>[p.path,p.db,p.redis,p.connections]),
    [['/local/ranked','db','redis',34],['/local/casual','db2','redis2',32]]);
  assert.deepEqual(shards.map(s=>s.used),[34,32]);
});
test('sum all connection pools before accepting another partition',()=>{
  const x=config();
  x.queues[1].db='db';
  assert.equal(plan(x).shards[0].used,66);
  x.shards[0].connectionBudget=65;
  assert.throws(()=>plan(x),/budget/);
});
test('refuse ambiguous, unsafe or unreachable routes',()=>{
  for(const change of [
    x=>x.queues.push({...x.queues[0],db:'db2'}),
    x=>x.queues[0].region='bad-name',
    x=>x.queues[0].db='notconfigured',
    x=>x.queues[0].lanes=3,
    x=>x.queues[0].workers=0,
    x=>x.shards[0].db='db;sql',
    x=>x.shards[0].redis='--help',
    x=>x.shards.push({...x.shards[0]})
  ]){
    const x=config();change(x);
    assert.throws(()=>plan(x));
  }
});
