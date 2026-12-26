import {readFileSync,writeFileSync} from 'node:fs';
import assert from 'node:assert/strict';
const root='benchmarks/';
const read=(version,name)=>readFileSync(root+'phase'+version+'-'+name,'utf8');
const load={};
for(const run of ['solo','bulk','ramp','lifecycle']) load[run]=[10,12].map(v=>JSON.parse(read(v,run+'.json')));
const readRows=name=>{
  const [header,...rows]=read(12,name+'.csv').trim().split(/\r?\n/);
  const keys=header.split(',');
  return rows.map(row=>Object.fromEntries(row.split(',').map((s,i)=>[keys[i],s])));
};
const averages={};
for(const name of ['season','validation','replay']){
  const rows=readRows(name);
  const fields=name==='season'?['trueClosePct','gap','mae','drift','recipientBias','carrierMAE','returnMAE','waitP95']:
    ['trueClosePct','gap','mae10','mae20','controlFlags','controlBoosts','newClosePct','p95s'];
  const groups={};
  for(const r of rows) {
    const policy=r.policy??r.mode;
    if(!/^P(10|12)_/.test(policy)) continue;
    const key=[name,r.population,r.day??0,policy].join('/');
    (groups[key]??=[]).push(r);
  }
  for(const [key,group] of Object.entries(groups)){
    assert.equal(group.length,name==='season'?20:name==='validation'?100:50);
    averages[key]=Object.fromEntries(fields.map(field=>[field,group.reduce((s,r)=>s+Number(r[field]),0)/group.length]));
  }
}
const recovery=JSON.parse(read(12,'recovery.json'));
assert.ok(recovery.soak.completedGames>0);
const data=JSON.stringify({load,averages,recovery}).replaceAll('<','\\u003c');
const template=readFileSync('phase12-dashboard.html','utf8');
writeFileSync(root+'phase12-dashboard.html',template.replace('/*REPORT_DATA*/null',()=>data));
