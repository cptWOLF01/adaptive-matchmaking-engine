import {writeFileSync} from 'node:fs';
const game=i=>'00000000-0000-4000-8000-'+String(i).padStart(12,'0');
const party=(id,games)=>({joined:0,members:[{id,ping:40,rating:{mean:1500,uncertainty:250,evidence:0,games}}]});
const rows=[];
for(let i=1;i<=5;i++){
  const stats={};
  for(const id of [1,2,3,4,5]){
    const perfect=id===1||id===3||id===2&&i<=3||id===4&&i>=3;
    stats[id]={role:'DUELIST',duels:{wins:perfect?10:5,attempts:10}};
  }
  const a=[1,2,3,4,5].map(id=>party(id,i-1));
  const b=[6,7,8,9,10].map(id=>party(i*10+id,0));
  rows.push({game:game(i),finishedAt:'2026-01-0'+i+'T12:00:00Z',teams:{a,b,probability:.5},winner:'B',stats});
}
const labels=[1,2,3,4,5].map(player=>({player,game:game(player<=2?4:5),
  split:player<=2?'TUNE':'HOLDOUT',expected:player===1||player===3?['REPORT_ANOMALY']:player===5?['SMURF']:[]}));
for(const [name,data] of Object.entries({games:rows,labels}))
  writeFileSync(new URL(name+'.jsonl',import.meta.url),data.map(r=>JSON.stringify(r)).join('\n')+'\n');
