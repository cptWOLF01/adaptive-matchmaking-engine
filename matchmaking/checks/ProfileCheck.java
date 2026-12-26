package mm;
import java.util.*;
import static mm.Engine.*;
public class ProfileCheck {
    static long gc(){
        return java.lang.management.ManagementFactory.getGarbageCollectorMXBeans().stream()
            .mapToLong(x->x.getCollectionCount()).sum();
    }
    public static void main(String[] args){
        var queue=new ArrayList<Party>();
        Random random=new Random(71);
        var stats=new HashMap<Integer,Telemetry.Stats>();
        for(int i=1;i<=500;i++){
            queue.add(new Party(i%4,List.of(new Player(i,new Rating(1500+random.nextGaussian()*200,50+random.nextInt(210)),40))));
            stats.put(i,new Telemetry.Stats(Telemetry.Role.DUELIST,new Performance.Score(i%13,12),null,null));
        }
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        var matches=competitive(queue,30,5,100);
        if(matches.size()!=50)throw new AssertionError();
        var reports=new ArrayList<Map<Integer,Telemetry.Stats>>();
        for(var game:matches){
            var map=new HashMap<Integer,Telemetry.Stats>();
            for(var side:List.of(game.a(),game.b()))
                for(int id:Performance.players(side))map.put(id,stats.get(id));
            reports.add(map);
        }
        for(boolean rating:List.of(false,true)){
            long[] elapsed=new long[31],cpu=new long[31],bytes=new long[31];
            int hash=0;
            long startGc=0;
            for(int k=-12;k<31;k++){
                if(k==0)startGc=gc();
                long c=bean.getCurrentThreadCpuTime(),m=bean.getCurrentThreadAllocatedBytes(),s=System.nanoTime();
                Object output;
                if(!rating)output=competitive(queue,30,5,100);
                else{
                    var model=new Competitive();
                    var robust=new Robust(true);
                    var results=new ArrayList<Map<Integer,Rating>>();
                    for(int i=0;i<50;i++)results.add(robust.finish(model,matches.get(i),i%2==0,
                        id->queue.get(id-1).members().getFirst().rating(),reports.get(i),new HashSet<>()));
                    output=results;
                }
                if(k>=0){
                    elapsed[k]=System.nanoTime()-s;
                    bytes[k]=bean.getCurrentThreadAllocatedBytes()-m;
                    cpu[k]=bean.getCurrentThreadCpuTime()-c;
                }
                hash=31*hash+output.hashCode();
            }
            Arrays.sort(elapsed);Arrays.sort(bytes);
            System.out.printf(Locale.ROOT,"%s,%s,%.4f,%.4f,%d,%.3f,%d,%d%n",args[0],rating?"ratings":"match",
                elapsed[15]/1e6,elapsed[29]/1e6,bytes[15],Arrays.stream(cpu).sum()/31e6,gc()-startGc,hash);
        }
    }
}
