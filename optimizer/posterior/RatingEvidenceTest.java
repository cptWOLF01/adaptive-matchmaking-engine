package mm;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static mm.Engine.*;

class RatingEvidenceTest {
    private Set<Integer> accelerated=new HashSet<>();
    Rating apply(Rating prior,int wins,int count,boolean won){
        var a=new ArrayList<Party>();
        var b=new ArrayList<Party>();
        for(int i=1;i<=10;i++)(i<=5?a:b).add(new Party(0,List.of(
            new Player(i,i==1?prior:new Rating(1500,60),40))));
        var match=new Match(a,b,.5);
        var stats=new Telemetry.Stats(Telemetry.Role.DUELIST,new Performance.Score(wins,count),null,null);
        return new Robust(true).finish(new Competitive(),match,won,
            id->id==1?prior:new Rating(1500,60),Map.of(1,stats),accelerated).get(1);
    }
    @Test void partialEvidenceNeedsCorroboration(){
        var strong=new Rating(1500,130,2,4);
        apply(strong,10,12,false);
        assertTrue(accelerated.isEmpty());
        apply(strong,12,12,true);
        assertTrue(accelerated.isEmpty());
        apply(strong,10,12,true);
        assertEquals(Set.of(1),accelerated);
    }
    @Test void moreReliableSamplesCarryMoreInformation(){
        var prior=new Rating(1500,60);
        var small=apply(prior,3,4,true);
        var normal=apply(prior,9,12,true);
        assertTrue(normal.mean()>small.mean());
        assertTrue(normal.uncertainty()<small.uncertainty());
    }
    @Test void provisionalPriorHandlesExtremeOpposition(){
        for(int i:new int[]{0,1,10,11,12})for(boolean win:List.of(true,false)){
            var r=apply(new Rating(800,320),i,12,win);
            assertTrue(Math.abs(r.mean()-800)<=115);
            assertTrue(r.uncertainty()>=25&&r.uncertainty()<=350);
        }
    }

    @Test void opponentsProvideBoundedEvidenceEvenWithoutOwnReport(){
        var a=new ArrayList<Party>();
        var b=new ArrayList<Party>();
        Rating prior=new Rating(1500,100);
        for(int i=1;i<=10;i++)(i<=5?a:b).add(new Party(0,List.of(new Player(i,prior,40))));
        var game=new Match(a,b,.5);
        double[] means=new double[4];
        int index=0;
        for(int wins:new int[]{2,6,10,12}){
            var row=new Telemetry.Stats(Telemetry.Role.DUELIST,new Performance.Score(wins,12),null,null);
            means[index++]=new Robust(true).finish(new Competitive(),game,true,
                    id->prior,Map.of(6,row),new HashSet<>()).get(1).mean();
        }
        assertTrue(means[0]>means[1] && means[1]>means[2]);
        assertEquals(means[1],means[3],1e-8);
        assertTrue(means[0]-means[2]<=50);
    }
}
