import {randomInt} from 'node:crypto';
export const knobs=Object.freeze({
  coordination:[10,15,20,25,30], latency:[.3,.4,.5,.6,.7],
  synergy:[8,11,14,17,20], uncertainty:[.01,.015,.0225,.035,.05],
  noise:[.035,.055,.075,.095,.115], exposure:[.65,.75,.85,.90,.95]
});
export const initial=Object.fromEntries(Object.entries(knobs).map(([key,v])=>[key,v[2]]));
export function validate(config){
  if(!config||Object.keys(config).length!==Object.keys(knobs).length||
    Object.entries(knobs).some(([key,values])=>!values.includes(config[key])))throw Error('Outside numeric allowlist');
}
export const avg=a=>a.reduce((n,v)=>n+v,0)/a.length;
export function parse(stdout,seeds){
  const lines=stdout.trim().split(/\r?\n/);
  if(lines.pop()!=='PASS'||lines.length!==2+2*seeds.length)throw Error('Incomplete correctness or evaluation output');
  const times=[100,500].map(n=>{
    const [tag,size,ms,p95,bytes]=lines.shift().split(',');
    if(tag!=='time'||+size!==n||![ms,p95,bytes].every(x=>Number.isFinite(+x)&&+x>0)||+p95<+ms)throw Error('Invalid timing');
    return {ms:+ms,p95:+p95,bytes:+bytes};
  });
  const out={small:times[0],large:times[1]};
  for(const mode of ['MIXED','CLEAN']){
    const records=seeds.map((seed,i)=>{
      const row=lines[2*i+(mode==='CLEAN'?1:0)].split(',');
      if(row.length!==30||+row[0]!==seed||row[2]!=='P12_'+mode||+row[3]!==25||
         row.some((v,k)=>k!==2&&(!v||!Number.isFinite(+v)))||+row[5]<1||
         +row[4]!==10*row[5]+Number(row[6])+Number(row[7]))throw Error('Invalid season output');
      return {balance:+row[8],error:+row[11],mae:+row[18],brier:+row[12],wait:+row[14],
        coverage:1000*row[5]/row[4],games:+row[5]};
    });
    out[mode]=Object.fromEntries(Object.keys(records[0]).map(k=>[k,avg(records.map(r=>r[k]))]));
  }
  return out;
}
export function diagnose(metrics){
  const m=metrics.MIXED;
  const gaps={fairness:(80-m.balance)/80,prediction:m.error/3-1,rating:m.mae/30-1,
    latency:metrics.large.ms/5-1,scaling:metrics.large.ms/(7*metrics.small.ms)-1};
  const worst=Object.keys(gaps).sort((a,b)=>gaps[b]-gaps[a])[0];
  return {context:gaps[worst]>0?worst:'balanced',gaps};
}
// Contextual bandit. Incremental sample-mean Q estimates, with bounded epsilon exploration.
export function update(table,context,action,reward){
  const key=context+'/'+action;
  const old=table[key]??{q:0,n:0};
  return {...table,[key]:{q:old.q+(reward-old.q)/(old.n+1),n:old.n+1}};
}
export function choose(config,context,table,random=n=>randomInt(n)){
  validate(config);
  const choices=[];
  for(const [name,values] of Object.entries(knobs)){
    for(const d of [-1,1]){
      const value=values[values.indexOf(config[name])+d];
      if(value===undefined)continue;
      const action=name+(d>0?'+':'-');
      const {q,n}=table[context+'/'+action]??{q:0,n:0};
      choices.push({action,q,n,config:{...config,[name]:value}});
    }
  }
  const fresh=choices.filter(c=>!c.n);
  const explore=random(100)<20;
  const best=Math.max(...choices.map(c=>c.q));
  const pool=explore?(fresh.length?fresh:choices):choices.filter(c=>c.q===best);
  const selected=pool[random(pool.length)];
  return {...selected,mode:explore||!selected.n?'explore':'exploit'};
}
export function compare(base,candidate){
  const reasons=[];
  let quality=0;
  for(const mode of ['MIXED','CLEAN']){
    const a=base[mode],b=candidate[mode];
    for(const key of ['balance','error','mae','brier','wait','coverage','games'])
      if(!Number.isFinite(a[key])||!Number.isFinite(b[key]))throw Error('Nonfinite result');
    const better=[b.balance-a.balance,a.error-b.error,a.mae-b.mae];
    if(better.some(x=>x<0))reasons.push(mode+' accuracy');
    if(b.coverage<a.coverage||b.wait>a.wait||b.games<a.games)reasons.push(mode+' reliability');
    if(b.brier>a.brier+.0005)reasons.push(mode+' Brier');
    quality+=(mode==='MIXED'?.7:.3)*(30*better[0]/80+20*better[1]/3+20*better[2]/30+
      10*(a.wait-b.wait)/Math.max(1,a.wait)+5*(b.coverage-a.coverage)/100);
  }
  const clip=x=>Math.max(-.1,Math.min(.1,x));
  let resources=0;
  for(const size of ['small','large']){
    const a=base[size],b=candidate[size];
    for(const k of ['ms','p95','bytes'])if(![a[k],b[k]].every(v=>Number.isFinite(v)&&v>0))throw Error('Invalid resource result');
    if(b.ms>1.25*a.ms||b.p95>1.5*a.p95||b.bytes>1.02*a.bytes)reasons.push(size+' resources');
    resources+=5*clip(1-b.ms/a.ms)+2.5*clip(1-b.bytes/a.bytes);
  }
  if(candidate.large.ms>5&&candidate.large.ms>=base.large.ms)reasons.push('latency ceiling');
  if(quality<=.05||quality+resources<=0)reasons.push('insufficient improvement');
  const score=quality+resources;
  return {quality,resources,score,reasons,pass:!reasons.length,
    reward:reasons.length?Math.min(-.25,score)-reasons.length*.25:score};
}
