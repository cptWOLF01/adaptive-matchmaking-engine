import {readFileSync,writeFileSync,mkdtempSync,rmSync,mkdirSync} from 'node:fs';
import {join,dirname} from 'node:path';
import {fileURLToPath} from 'node:url';
import {execFileSync} from 'node:child_process';
import {createHash} from 'node:crypto';
import {parse,validate,initial} from './policy.mjs';

export const root=dirname(fileURLToPath(import.meta.url));
const files=['Engine','Robust','Competitive','Telemetry','Season','Performance','SimulatedScores'].map(x=>'engine/'+x+'.java');
const edits={
  'engine/Engine.java':{uncertainty:['.0225','*uncertainty*uncertainty']},
  'engine/Competitive.java':{coordination:['20.0','*(party.members().size()-1)'],
    latency:['.5','*Math.max(0,p.ping()-40)'],synergy:['14','*residual,-60,90']},
  'engine/Robust.java':{noise:['.075','*Math.clamp((prior.uncertainty()-60)'],exposure:['.85','*exposure.getOrDefault']}
};
const inputs=[...files,'Evaluate.java','policy.mjs','sandbox.mjs','agent.mjs','tests.mjs'];
export function fingerprint(){
  const hash=createHash('sha256');
  for(const name of inputs)hash.update(name).update(readFileSync(join(root,name)));
  return hash.digest('hex');
}
export function render(name,config){
  if(!files.includes(name))throw Error('Invalid source');
  let source=readFileSync(join(root,name),'utf8');
  if(config)validate(config);
  for(const [key,[literal,suffix]] of Object.entries(edits[name]??{})){
    const pattern=literal+suffix;
    if(source.split(pattern).length!==2||+literal!==initial[key])throw Error('Frozen source mismatch '+key);
    const value=config?(config[key]===initial[key]?literal:String(config[key])):'Settings.'+key;
    source=source.replace(pattern,value+suffix);
  }
  return source;
}
export function sandbox(){
  const state=join(root,'state');
  mkdirSync(state,{recursive:true});
  const cwd=mkdtempSync(join(state,'trial-'));
  const cleanup=()=>rmSync(cwd,{recursive:true,force:true});
  const env={};
  for(const k of ['PATH','SystemRoot','JAVA_HOME','WINDIR','LANG','LC_ALL'])if(process.env[k])env[k]=process.env[k];
  env.TEMP=env.TMP=env.TMPDIR=cwd;
  const options={cwd,env,windowsHide:true,stdio:['ignore','pipe','pipe'],encoding:'utf8',timeout:20000,maxBuffer:131072};
  try{
    for(const name of files)writeFileSync(join(cwd,name.slice(7)),render(name));
    writeFileSync(join(cwd,'Evaluate.java'),readFileSync(join(root,'Evaluate.java')));
    const settings=Object.keys(initial).map(k=>'static final double '+k+'=Double.parseDouble(System.getProperty("'+k+'"));').join('\n');
    writeFileSync(join(cwd,'Settings.java'),'package mm; final class Settings {\n'+settings+'\n}');
    execFileSync('javac',['-J-Xmx192m','-proc:none','-d','.',...files.map(n=>n.slice(7)),'Evaluate.java','Settings.java'],options);
    return {cleanup,run(config,seeds){
      validate(config);
      if(!seeds.length||seeds.length>8||seeds.some(x=>!Number.isSafeInteger(x)||x<1))throw Error('Invalid seeds');
      const args=Object.keys(initial).map(k=>'-D'+k+'='+config[k]);
      const raw=execFileSync('java',['-Xmx192m','-XX:ActiveProcessorCount=2','-XX:TieredStopAtLevel=1',
        ...args,'-cp','.', 'mm.Evaluate',...seeds.map(String)],options);
      return {metrics:parse(raw,seeds),raw};
    }};
  }catch(e){cleanup();throw e;}
}
export function exportSources(dir,config){
  validate(config);
  mkdirSync(dir);
  for(const name of Object.keys(edits))writeFileSync(join(dir,name.slice(7)),render(name,config));
}
