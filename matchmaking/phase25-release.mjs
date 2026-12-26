import {mkdirSync,copyFileSync,readFileSync,writeFileSync,lstatSync} from 'node:fs';
import {dirname,join} from 'node:path';
import {createHash} from 'node:crypto';
import {spawnSync,execFileSync} from 'node:child_process';
import {configure} from './phase24-security.mjs';
import {plan} from './phase14-storage.mjs';

const files=['FREEZE.md','checks/profile-paired.csv','README.md','REPORT.md','checks/final-speed.csv','checks/final-diagnostics.csv',
  ...['release','refined','posterior','final'].map(label=>'checks/validation-'+label+'.csv'),
  'RELEASE.md','checks/QuickCheck.java','checks/QualityCheck.java','checks/validation-prior.csv','checks/validation-tuned.csv',
  ...['before','after'].flatMap(label=>[1,2,3].map(n=>'checks/check-'+label+'-'+n+'.csv')),
  'target/engine-phase25.jar','compose.yaml','phase23.json','phase23-dashboard.html',
  'phase13-services.mjs','phase14-server.mjs','phase14-storage.mjs','phase15-server.mjs',
  'phase20-server.mjs','phase23-server.mjs','phase23-monitor.mjs','phase23-recovery.mjs',
  'phase24-security.mjs','phase25-server.mjs','phase25-release.mjs','phase25-endurance.mjs',
  'phase25-soak.json','PHASE23.md','PHASE25.md',
  ...['schema','competition','regions','integrity'].map(x=>'src/main/resources/'+x+'.sql')];
const [action,destination]=process.argv.slice(2);
function checksum(path){
  if(!lstatSync(path).isFile())throw Error('Invalid release file '+path);
  return createHash('sha256').update(readFileSync(path)).digest('hex');
}
function verify(dir){
  const hashes=JSON.parse(readFileSync(join(dir,'checksums.json'),'utf8'));
  for(const file of files)if(checksum(join(dir,file))!==hashes[file])throw Error('Checksum mismatch '+file);
  const config=JSON.parse(readFileSync(join(dir,'phase23.json'),'utf8'));
  plan({...config,ha:true});
  console.log('Verified',files.length,'release files');
}
if(action==='pack'&&destination){
  mkdirSync(destination,{mode:0o700});
  const hashes={};
  for(const file of files){
    const path=join(destination,file);
    mkdirSync(dirname(path),{recursive:true});
    const source=file==='README.md'?'checks/runtime.md':file;
    hashes[file]=checksum(source);
    copyFileSync(source,path);
  }
  writeFileSync(join(destination,'checksums.json'),JSON.stringify(hashes,null,2));
  verify(destination);
}else if(action==='verify')verify(destination||'.');
else if(['init','serve'].includes(action)&&!destination){
  verify('.');
  configure();
  if(!/^[a-z][a-z0-9_-]{0,50}$/.test(process.env.COMPOSE_PROJECT_NAME||''))throw Error('Set a stable COMPOSE_PROJECT_NAME');
  if(Number(process.versions.node.split('.')[0])<22)throw Error('Use Node 22 or newer');
  const version=spawnSync('java',['-version'],{encoding:'utf8'});
  if(version.status!==0||!(Number(version.stderr.match(/version .(\d+)/)?.[1])>=21))throw Error('Use Java 21 or newer');
  execFileSync('docker',['compose','--profile','phase14','config','--quiet'],{stdio:'inherit'});
  if(action==='init')execFileSync('docker',['compose','--profile','phase14','up','-d','--wait'],{stdio:'inherit'});
  process.argv=[process.execPath,'phase25-server.mjs',action];
  await import('./phase25-server.mjs');
}else throw Error('Use pack NEW_DIRECTORY, verify [DIRECTORY], init or serve');






