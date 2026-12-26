package mm;
import java.util.*;
import static mm.Engine.*;

public final class QuickCheck {
    public static void main(String[] args){
        var input=new ArrayList<Party>();
        var r=new Random(71);
        for(int id=1;id<=500;id++)
            input.add(new Party(id%4,List.of(new Player(id,new Rating(1500+r.nextGaussian()*200,50+r.nextInt(210)),40))));
        long[] timings=new long[31];
        long[] alloc=new long[timings.length];
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        int hash=0;
        for(int i=-12;i<timings.length;i++){
            long mem=bean.getCurrentThreadAllocatedBytes(),start=System.nanoTime();
            var matches=competitive(input,30,5,100);
            if(i>=0){
                timings[i]=System.nanoTime()-start;
                alloc[i]=bean.getCurrentThreadAllocatedBytes()-mem;
            }
            if(matches.size()!=50)throw new AssertionError(matches.size());
            hash=31*hash+matches.hashCode();
        }
        Arrays.sort(timings);Arrays.sort(alloc);
        System.out.printf(Locale.ROOT,"500 solo,50 matches,median %.3f ms,p95 %.3f ms,allocated %d bytes,hash %d%n",
            timings[15]/1e6,timings[29]/1e6,alloc[15],hash);
        System.out.println(Season.HEADER);
        for(int seed=71;seed<=73;seed++)
            System.out.println(new Season(seed,200,Season.Mode.MIXED,12).run(25).getLast());
    }
}
