package mm;
import java.util.*;
import java.nio.file.*;
import static mm.Engine.*;

final class Models {
    static final boolean enabled=Boolean.getBoolean("candidate");
    static final boolean collect=Boolean.getBoolean("collect");
    static final double power=parameter("power",1,.5,1.6),process=parameter("process",5,1,14),
        observation=parameter("observation",1,.65,1.6),blend=parameter("blend",.1,.01,.3);
    static double parameter(String name,double fallback,double low,double high){
        double v=Double.parseDouble(System.getProperty(name,""+fallback));
        if(!(v>=low&&v<=high))throw new IllegalArgumentException(name);
        return v;
    }
    // One Newton step on the Gaussian prior and weighted Bernoulli log likelihood.
    static Rating posterior(Rating prior,Rating legacy,double residual,double p,double credit,int size){
        double slope=Math.log(10)/(400*size),v=prior.uncertainty()*prior.uncertainty();
        double precision=1/Math.max(1,v)+power*credit*slope*slope*p*(1-p);
        double move=power*credit*slope*residual/precision;
        return new Rating(prior.mean()+Math.clamp(move,-65,65),Math.max(30,Math.sqrt(1/precision)),
            legacy.evidence(),legacy.games());
    }
    // Scalar random walk and extended Kalman measurement update. Account for
    // partial trust using Joseph covariance with the effective gain.
    static double variance(double sd){return sd*sd+process*process;}
    static double corrected(double v,double k,double slope,double noise){
        double a=1-k*slope;
        return Math.sqrt(v*a*a+k*k*noise);
    }
    private static final ThreadLocal<double[]> BUFFER=ThreadLocal.withInitial(()->new double[9]);
    static double[] features(Match m){
        double[] x=BUFFER.get();Arrays.fill(x,0);
        x[0]=m.probability()-.5;
        for(int s=0;s<2;s++){
            var side=s==0?m.a():m.b();
            int sign=s==0?1:-1;
            double lo=Double.MAX_VALUE,hi=-Double.MAX_VALUE;
            for(int j=0;j<side.size();j++){
                var party=side.get(j);
                int n=party.members().size();
                x[1]+=sign*n*(n-1);
                for(int i=0;i<n;i++){
                    var player=party.members().get(i);
                    var r=player.rating();
                    x[2]+=sign*(r.mean()-1500);
                    x[3]+=sign*r.uncertainty();
                    x[4]+=sign*player.ping();
                    x[5]+=sign*r.evidence();
                    x[6]+=sign*Math.min(30,r.games());
                    hi=Math.max(hi,r.mean());lo=Math.min(lo,r.mean());
                }
            }
            x[7]+=sign*hi;x[8]+=sign*lo;
        }
        return x;
    }
    static void record(Match m,double y){
        var b=new StringBuilder();
        for(double v:features(m))b.append(v).append(',');
        System.out.println(b.append(y));
    }
    record Tree(int[] feature,double[] cut,int[] left,int[] right,double[] leaves){
        double predict(double[] x,int sign){
            int n=0;
            while(n>=0)n=sign*x[feature[n]]<=cut[n]?left[n]:right[n];
            return leaves[-1-n];
        }
    }
    static final Tree[] trees=enabled?load():new Tree[0];
    static Tree[] load(){
        try{
            var sc=new Scanner(Path.of("forest.txt")).useLocale(Locale.ROOT);
            var result=new Tree[sc.nextInt()];
            if(result.length==0)throw new IllegalArgumentException("Empty forest");
            for(int t=0;t<result.length;t++){
                int n=sc.nextInt();
                var tree=new Tree(new int[n],new double[n],new int[n],new int[n],new double[n+1]);
                for(int i=0;i<n;i++){
                    tree.feature[i]=sc.nextInt();tree.cut[i]=sc.nextDouble();
                    tree.left[i]=sc.nextInt();tree.right[i]=sc.nextInt();
                }
                for(int i=0;i<=n;i++)tree.leaves[i]=sc.nextDouble();
                result[t]=tree;
            }
            sc.close();return result;
        }catch(Exception e){throw new IllegalStateException(e);}
    }
    static double predict(double[] x,int sign){
        double score=0;
        for(var t:trees)score+=t.predict(x,sign);
        return 1/(1+Math.exp(-score));
    }
    static Match reprice(Match m){
        var x=features(m);
        double p=(predict(x,1)+1-predict(x,-1))*.5;
        return new Match(m.a(),m.b(),m.probability()+blend*(p-m.probability()));
    }
    public static void main(String[] args) throws Exception {
        if(collect){
            for(int i=0;i<10;i++)new Season(50000001L+i,200,
                i%2==0?Season.Mode.MIXED:Season.Mode.CLEAN,12).run(25);
        }else{
            for(String line:Files.readAllLines(Path.of("verify.csv")))
                System.out.println(predict(Arrays.stream(line.split(",")).mapToDouble(Double::parseDouble).toArray(),1));
        }
    }
}
