import {readFileSync,writeFileSync,mkdtempSync,rmSync,copyFileSync} from 'node:fs';
import {execFileSync} from 'node:child_process';
import {join,dirname} from 'node:path';
import {fileURLToPath} from 'node:url';
import assert from 'node:assert/strict';
const dir=dirname(fileURLToPath(import.meta.url));
const engine=join(dir,'../engine');
const source=readFileSync(join(engine,'Season.java'),'utf8');
const ref=JSON.parse(readFileSync(join(dir,'../../diagnostics/results.json'))).rows;
const tmp=mkdtempSync(join(dir,'trial-'));
let code=source;
function replace(old,value){
  assert.equal(code.split(old).length,2);
  code=code.replace(old,value);
}
replace('public static void main(String[] args) {',readFileSync(join(dir,'instrument.txt'),'utf8')+
  '\npublic static void main(String[] args) {if(args.length==0){diagnosticRun();return;}');
replace('if (mode.optimized()) party=competitive.project(party);',
  'party=projectForTest(party,experiment.equals("skill")||experiment.equals("combined"),experiment.equals("party")||experiment.equals("combined"));');
replace('double actual=probability(gap);','double actual=probability(gap);auditLobby(game,actual);');
const names=['Season','Engine','Competitive','Robust','Performance','SimulatedScores','Telemetry'].map(n=>n+'.java');
let raw;
try{
  for(const n of names)copyFileSync(join(engine,n),join(tmp,n));
  writeFileSync(join(tmp,'Season.java'),code);
  const opts={cwd:tmp,timeout:25000,encoding:'utf8'};
  execFileSync('javac',['-proc:none','-d','.',...names],opts);
  raw=execFileSync('java',['-XX:TieredStopAtLevel=1','-Xmx192m','-cp','.','mm.Season'],opts);
}finally{rmSync(tmp,{recursive:true,force:true});}
const header=source.match(/String HEADER="([^"]+)"/)[1].split(',');
const cohorts=raw.split(/\r?\n/).filter(x=>x.startsWith("cohort,"));
assert.equal(cohorts.length,2400);
writeFileSync(join(dir,"cohorts.csv"),["type,scenario,seed,player,group,games,absoluteError",...cohorts].join("\n")+"\n");
raw=raw.split(/\r?\n/).filter(x=>!x.startsWith("cohort,")).join("\n");
const rows=raw.trim().split(/\r?\n/).map(line=>{
  const [scenario,csv,...others]=line.split('|');
  const old=ref.find(r=>r.scenario===scenario&&r.seed===Number(csv.split(',')[0]));
  assert.ok(old);assert.equal(old.entries,Number(csv.split(',')[4]));assert.equal(old.blocked,Number(csv.split(',')[6]));
  const values=csv.split(',');
  const r=Object.fromEntries(header.map((h,i)=>[h,h==='mode'?values[i]:Number(values[i])]));
  const [feasible,solo,skill,party,both]=others.map(Number);
  const close=Math.round(r.trueClosePct*r.games/100);
  return {scenario,...r,feasible,solo,avoidable:feasible-close,impossible:r.games-feasible,
    coverage:1000*r.games/r.entries,ceiling:100*feasible/r.games,soloCeiling:100*solo/r.games,
    fixedSkillPP:scenario==='current'?100*skill/r.games:null,
    fixedPartyPP:scenario==='current'?100*party/r.games:null,
    fixedBothPP:scenario==='current'?100*both/r.games:null};
});
assert.equal(rows.length,30);
const summary={};
for(const name of ['current','clean','skill','party','combined']){
  const group=rows.filter(r=>r.scenario===name);
  assert.equal(new Set(group.map(r=>r.seed)).size,6);
  for(const r of group){
    const b=rows.find(x=>x.seed===r.seed&&x.scenario==='current');
    assert.equal(r.entries,b.entries);assert.equal(r.blocked,b.blocked);
    assert.equal(r.games*10+r.blocked+r.expired,r.entries);
  }
  const sum=k=>group.reduce((a,r)=>a+r[k],0);
  const keys=['trueClosePct','oddsErrorPP','mae','waitP95','coverage','ceiling','soloCeiling'];
  if(name==='current')keys.push('fixedSkillPP','fixedPartyPP','fixedBothPP');
  summary[name]={games:sum('games'),avoidable:sum('avoidable'),impossible:sum('impossible'),
     ...Object.fromEntries(keys.map(k=>[k,+(sum(k)/6).toFixed(4)]))};
}
console.table(summary);
writeFileSync(join(dir,'results.json'),JSON.stringify({summary,rows},null,2));
const fields=Object.keys(rows[0]);
writeFileSync(join(dir,'results.csv'),[fields.join(','),...rows.map(r=>fields.map(k=>r[k]).join(','))].join('\n')+'\n');


