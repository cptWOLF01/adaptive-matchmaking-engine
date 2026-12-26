package mm;

import java.util.*;
import static mm.Engine.*;

/** Fixed measurement harness. Candidates can change numeric coefficients only. */
public final class Evaluate {
    static void require(boolean value){if(!value)throw new AssertionError("Correctness gate failed");}
    static Party party(int start,int n,int ping){
        var members=new ArrayList<Player>();
        for(int i=0;i<n;i++)members.add(new Player(start+i,new Rating(1500,70),ping));
        return new Party(0,members);
    }
    static void checks(){
        var input=List.of(party(1,3,40),party(4,2,50),party(6,5,30),party(11,1,101));
        var result=competitive(input,10,5,100);
        require(result.size()==1 && result.equals(competitive(input,10,5,100)));
        var game=result.getFirst();
        require(Double.isFinite(game.probability())&&game.probability()>0&&game.probability()<1);
        var seen=new HashSet<Integer>();
        for(var team:List.of(game.a(),game.b())){
            int size=0;
            for(var group:team){
                require(input.contains(group));
                for(var p:group.members()){require(p.ping()<=100&&seen.add(p.id()));size++;}
            }
            require(size==5);
        }
        try{competitive(List.of(input.getFirst(),input.getFirst()),0,5,100);throw new AssertionError("duplicate");}
        catch(IllegalArgumentException expected){}
        var model=new Competitive();
        var ratings=new Robust(true).finish(model,game,true,i->new Rating(1500,70),Map.of(),new HashSet<>());
        require(ratings.size()==10);
        for(var r:ratings.values())require(r.games()==1&&Double.isFinite(r.mean())&&r.uncertainty()>0);
    }
    static volatile int sink;
    static void timing(int size){
        var input=new ArrayList<Party>();
        var rng=new Random(71);
        for(int i=1;i<=size;i++)input.add(new Party(i%4,List.of(new Player(i,
                new Rating(1500+rng.nextGaussian()*200,50+rng.nextInt(210)),40))));
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        long[] ns=new long[21],bytes=new long[21];
        for(int i=-10;i<ns.length;i++){
            long mem=bean.getCurrentThreadAllocatedBytes(),start=System.nanoTime();
            var matches=competitive(input,30,5,100);
            if(i>=0){ns[i]=System.nanoTime()-start;bytes[i]=bean.getCurrentThreadAllocatedBytes()-mem;}
            require(matches.size()==size/10);
            sink=matches.hashCode();
        }
        Arrays.sort(ns);Arrays.sort(bytes);
        require(bytes[10]>0);
        System.out.println("time,"+size+","+ns[10]/1e6+","+ns[19]/1e6+","+bytes[10]);
    }
    public static void main(String[] args){
        Locale.setDefault(Locale.ROOT);
        checks();
        timing(100);
        timing(500);
        for(String arg:args)for(var mode:List.of(Season.Mode.MIXED,Season.Mode.CLEAN))
            System.out.println(new Season(Long.parseLong(arg),200,mode,12).run(25).getLast());
        System.out.println("PASS");
    }
}
