import os,sys,subprocess,json,tempfile,hashlib,shutil
from pathlib import Path
ROOT=Path(__file__).resolve().parent.parent
HERE=ROOT/'ml'
sys.path.insert(0,str(ROOT/'deps'))
os.environ['OMP_NUM_THREADS']='1'
os.environ['OPENBLAS_NUM_THREADS']='1'
import numpy as np
import lightgbm as lgb
from scipy.special import ndtr

# Only exact, reviewed insertion points in disposable source copies.
changes={
'Season': [('double error=outcome-game.probability();',
            'if(Models.collect)Models.record(game,outcome); double error=outcome-game.probability();')],
'Engine':[('result.add(new Match(a.parties, b.parties, probability(gap)));',
           'Match pick=new Match(a.parties,b.parties,probability(gap)); result.add(Models.enabled?Models.reprice(pick):pick);')],
'Competitive':[('Rating next=r.update(Policy.ADAPTIVE,residual*credit,size);',
                'Rating next=r.update(Policy.ADAPTIVE,residual*credit,size); if(Models.enabled)next=Models.posterior(r,next,residual,game.probability(),credit,size);')],
'Robust':[('double variance=team.uncertainty()*team.uncertainty()+25;',
           'double variance=Models.enabled?Models.variance(team.uncertainty()):team.uncertainty()*team.uncertainty()+25;'),
          ('double gain=variance*slope','if(Models.enabled)noise*=Models.observation; double gain=variance*slope'),
          ('double shift=(1-weight)*(team.mean()-prior.mean())+weight*gain*residual;',
           'double shift=(1-weight)*(team.mean()-prior.mean())+weight*gain*residual; if(Models.enabled)shift=team.mean()-prior.mean()+weight*gain*(residual-slope*(team.mean()-prior.mean()));'),
          ('double uncertainty=Math.sqrt(variance*(1-(1-discount)*weight*gain*slope));',
           'double uncertainty=Models.enabled?Models.corrected(variance,(1-discount)*weight*gain,slope,noise):Math.sqrt(variance*(1-(1-discount)*weight*gain*slope));')]}
files=[ROOT/'engine'/(x+'.java') for x in ('Competitive','Engine','Performance','Robust','Season','SimulatedScores','Telemetry')]
def fingerprint():
    return hashlib.sha256(b''.join(p.read_bytes() for p in files+[ROOT/'policy.mjs',ROOT/'Evaluate.java',HERE/'Models.java',HERE/'gate.mjs',Path(__file__)])).hexdigest()
def run(w,args,data=None):
    env={k:v for k,v in os.environ.items() if k.upper() in ('PATH','SYSTEMROOT','WINDIR','JAVA_HOME','LANG')}
    env.update(TEMP=str(w),TMP=str(w),TMPDIR=str(w))
    return subprocess.run(args,cwd=w,text=True,input=data,capture_output=True,check=True,timeout=30,env=env).stdout
def compile_engine(w):
    for src in files:
        code=src.read_text()
        for old,new in changes.get(src.stem,[]):
            if code.count(old)!=1:raise ValueError('unexpected engine revision: '+src.name)
            code=code.replace(old,new)
        (w/src.name).write_text(code)
    shutil.copy(ROOT/'Evaluate.java',w)
    shutil.copy(HERE/'Models.java',w)
    run(w,['javac','-proc:none','-J-Xmx192m','-d','.',*[x.name for x in w.glob('*.java')]])
def java(w,args):
    return run(w,['java','-Xmx192m','-XX:ActiveProcessorCount=2','-XX:TieredStopAtLevel=1','-cp','.',*args])
def train(w,out):
    from io import StringIO
    raw=java(w,['-Dcollect=true','mm.Models'])
    data=np.loadtxt(StringIO(raw),delimiter=',')
    X,y=data[:,:-1],data[:,-1]
    if X.shape[1]!=9 or not np.isfinite(X).all() or set(y)!={0.,1.}:raise ValueError('invalid training data')
    dataset=lgb.Dataset(np.vstack([X,-X]),label=np.r_[y,1-y])
    booster=lgb.train(dict(objective='binary',num_leaves=5,min_data_in_leaf=100,
        learning_rate=.045,num_threads=1,deterministic=True,force_col_wise=True,
        seed=157,verbosity=-1),dataset,num_boost_round=20)
    booster.save_model(str(out/'model.txt'))
    trees=booster.dump_model()['tree_info']
    lines=[str(len(trees))]
    for info in trees:
        nodes=[];leaves=[]
        def visit(t):
            if 'leaf_value' in t:
                leaves.append(t['leaf_value'])
                return -len(leaves)
            if t['decision_type']!='<=':raise ValueError('unsupported tree')
            i=len(nodes);nodes.append(None)
            left=visit(t['left_child']);right=visit(t['right_child'])
            nodes[i]='%d %.17g %d %d'%(t['split_feature'],t['threshold'],left,right)
            return i
        visit(info['tree_structure'])
        if not nodes:raise ValueError('constant tree')
        lines.extend([str(len(nodes)),*nodes,' '.join(map(str,leaves))])
    forest=w/'forest.txt'
    forest.write_text('\n'.join(lines))
    shutil.copy(forest,out)
    np.savetxt(w/'verify.csv',X[:64],delimiter=',')
    actual=np.array(java(w,['-Dcandidate=true','mm.Models']).splitlines(),float)
    np.testing.assert_allclose(actual,booster.predict(X[:64]),atol=1e-11,rtol=0)
    return {'games':len(y),'trees':len(trees),'verifiedPredictions':64,'trainingSeeds':[50000001,50000010]}
def evaluate(w,params,seeds):
    args=[] if params is None else ['-Dcandidate=true',*['-D'+k+'='+str(v) for k,v in params.items()]]
    return java(w,[*args,'mm.Evaluate',*map(str,seeds)])
def gate(w,base,trial,seeds):
    return json.loads(run(w,['node',str(HERE/'gate.mjs')],json.dumps(dict(base=base,trial=trial,seeds=seeds))))

# Gaussian process regression on normalized settings, RBF kernel and expected improvement.
def propose(history,rng):
    if len(history)<3:
        return np.array([[.5,.35,.35,.2],[.1,.75,.65,.6],[.85,.15,.1,.4]][len(history)]),None
    X=np.array([h['unit'] for h in history])
    y=np.array([h['reward'] for h in history])
    y=(y-y.mean())/max(y.std(),.01)
    def kernel(a,b):
        return np.exp(-np.sum((a[:,None]-b[None,:])**2,axis=2)/(.4**2*2))
    pool=rng.random((512,4))
    pool[:256]=np.clip(X[y.argmax()]+rng.normal(0,.14,(256,4)),0,1)
    L=np.linalg.cholesky(kernel(X,X)+.035*np.eye(len(X)))
    cross=np.linalg.solve(L,kernel(X,pool))
    mean=cross.T@np.linalg.solve(L,y)
    sd=np.sqrt(np.maximum(1e-10,1-(cross**2).sum(axis=0)))
    improve=mean-y.max()-.03
    z=improve/sd
    ei=improve*ndtr(z)+sd*np.exp(-.5*z*z)/np.sqrt(2*np.pi)
    ei[np.max(kernel(X,pool),axis=0)>.99999]=-1
    j=ei.argmax()
    return pool[j],float(ei[j])
def config(x):
    return {key:round(float(lo+v*(hi-lo)),5) for v,(key,lo,hi) in zip(x,
        [('power',.5,1.6),('process',1,14),('observation',.65,1.6),('blend',.01,.3)],strict=True)}
def paired(w,params,seeds):
    base=evaluate(w,None,seeds)
    trial=evaluate(w,params,seeds)
    return dict(seeds=seeds,baseRaw=base,trialRaw=trial,**gate(w,base,trial,seeds))
def save(path,obj):
    tmp=path.with_suffix('.partial')
    tmp.write_text(json.dumps(obj,indent=2,allow_nan=False))
    tmp.replace(path)
def main():
    out=HERE/'runs'/sys.argv[1]
    if not sys.argv[1].isalnum():raise ValueError('Use a new simple run ID')
    out.mkdir(parents=True)
    locked=fingerprint()
    rng=np.random.default_rng(63001)
    history=[]
    with tempfile.TemporaryDirectory(dir=out) as temp:
        w=Path(temp)
        compile_engine(w)
        info=train(w,out)
        info.update(fingerprint=locked,lightgbm=lgb.__version__)
        save(out/'training.json',info)
        print(info,flush=True)
        seeds=[51000001,51000002,51000003]
        base=evaluate(w,None,seeds)
        save(out/'baseline.json',dict(seeds=seeds,raw=base))
        for i in range(12):
            if fingerprint()!=locked:raise RuntimeError('Frozen input changed')
            x,ei=propose(history,rng)
            h=dict(cycle=i+1,unit=x.tolist(),ei=ei,params=config(x),seeds=seeds)
            try:
                trial=evaluate(w,h['params'],seeds)
                h.update(raw=trial,**gate(w,base,trial,seeds))
                check=h['comparison']
                h['reward']=check['reward']
                h['status']='rejected'
                if check['pass']:
                    h['validation']=paired(w,h['params'],list(range(52000000+i*10,52000006+i*10)))
                    if h['validation']['comparison']['pass']:h['status']='eligible'
                    else:h.update(status='rejected on validation',reward=-2)
            except (subprocess.SubprocessError,ValueError) as e:
                h.update(status='failed',reward=-10,reason=str(e),stderr=str(getattr(e,'stderr',''))[:1000])
            history.append(h)
            save(out/('cycle%02d.json'%(i+1)),h)
            print(i+1,h['status'],h['reward'],h.get('candidate',{}).get('MIXED'),flush=True)
        valid=[h for h in history if 'comparison' in h and h['status']!='failed']
        eligible=[h for h in valid if h['status']=='eligible']
        lead=max(eligible or valid,key=lambda h:h['comparison']['quality'])
        final=paired(w,lead['params'],list(range(53000001,53000007)))
        if fingerprint()!=locked:raise RuntimeError('Frozen input changed')
        keep=bool(eligible) and final['comparison']['pass']
        final.update(cycle=lead['cycle'],params=lead['params'],eligible=len(eligible),retained=keep,
                     best=lead['params'] if keep else None)
        save(out/'final.json',final)
        print(final['cycle'],keep,final['comparison'],flush=True)
if __name__=='__main__':
    try:main()
    except subprocess.CalledProcessError as e:
        print(e.stderr,file=sys.stderr)
        raise
