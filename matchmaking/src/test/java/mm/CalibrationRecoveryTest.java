package mm;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static mm.Engine.*;
import static mm.Telemetry.*;

class CalibrationRecoveryTest {
    private final Rating provisional=new Rating(1100,260);
    private final Rating stable=new Rating(1500,60);
    private final Match match=new Match(side(1),side(6),.5);
    private List<Party> side(int start) {
        var result=new ArrayList<Party>();
        for(int i=start;i<start+5;i++)
            result.add(new Party(0,List.of(new Player(i,i==1?provisional:stable,30))));
        return result;
    }
    private Rating apply(Robust policy,int wins,boolean won) {
        return policy.finish(new Competitive(),match,won,id->id==1?provisional:stable,
                Map.of(1,new Stats(Role.DUELIST,new Performance.Score(wins,12),null,null)),new HashSet<>()).get(1);
    }

    @Test void provisionalSurpriseRetainsHeadroomAndLearnsFaster() {
        var old=apply(new Robust(),11,true);
        var updated=apply(new Robust(true),11,true);
        assertTrue(updated.mean()>old.mean());
        assertTrue(updated.mean()-provisional.mean()<=115);
        assertTrue(updated.uncertainty()>=old.uncertainty());
    }

    @Test void repeatedUncorroboratedPerfectReportsStillLoseInfluence() {
        var model=new Robust(true);
        apply(model,12,false);
        apply(model,12,false);
        var restored=new Robust(true);
        restored.restore(1,model.history(1));
        Rating third=apply(restored,12,false);
        assertTrue(restored.history(1).risk()>=.8);
        assertTrue(third.mean()<provisional.mean());
    }

    @Test void deterministicPairedSchedule() {
        var baseline=new Season(7,100,Season.Mode.MIXED,10).run(20).getFirst().split(",");
        var run=new Season(7,100,Season.Mode.MIXED,12).run(20);
        assertEquals(run,new Season(7,100,Season.Mode.MIXED,12).run(20));
        var row=run.getFirst().split(",");
        assertEquals("P12_MIXED",row[2]);
        for(int i:new int[]{4,6,17}) assertEquals(baseline[i],row[i]);
    }

    @Test void consecutivePerfectReportsFallBackEvenWhenTheTeamWins() {
        var policy=new Robust(true);
        apply(policy,12,true);
        Rating repeated=apply(policy,12,true);
        var reference=new Competitive().finish(match,true,id->id==1?provisional:stable);
        assertEquals(reference.get(1),repeated);
        assertEquals(2,policy.history(1).streak());
    }

    @Test void repeatedUnevenPartiesDiscountBothDirections() {
        var partner=new Rating(1900,60);
        var group=new Party(0,List.of(new Player(2,stable,20),new Player(3,partner,20)));
        var game=new Match(List.of(group),List.of(new Party(0,List.of(
                new Player(4,stable,20),new Player(5,stable,20)))),.5);
        for(boolean won:List.of(false,true)) {
            var old=new Competitive();
            old.restore(group,8,0);
            var stats=Map.of(2,new Stats(Role.DUELIST,new Performance.Score(won?9:3,12),null,null));
            var fresh=new Robust(true).finish(new Competitive(),game,won,id->id==3?partner:stable,stats,new HashSet<>());
            var repeat=new Robust(true).finish(old,game,won,id->id==3?partner:stable,stats,new HashSet<>());
            assertTrue(Math.abs(repeat.get(2).mean()-1500)<Math.abs(fresh.get(2).mean()-1500));
        }
    }
}
