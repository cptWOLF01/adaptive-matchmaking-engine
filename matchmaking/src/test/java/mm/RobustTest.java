package mm;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static mm.Engine.*;
import static mm.Telemetry.*;

class RobustTest {
    private final Rating prior=new Rating(1500,200);
    private final Party a=new Party(0,List.of(new Player(1,prior,30),new Player(2,prior,30)));
    private final Party b=new Party(0,List.of(new Player(3,prior,30),new Player(4,prior,30)));
    private final Match game=new Match(List.of(a),List.of(b),.5);

    private Stats duel(int wins) {
        return new Stats(Role.DUELIST,new Performance.Score(wins,12),null,null);
    }

    private Map<Integer,Rating> update(Robust robust,boolean win,Map<Integer,Stats> stats) {
        return robust.finish(new Competitive(),game,win,id->prior,stats,new HashSet<>());
    }

    @Test void repeatedImplausibleClaimsLoseInfluenceAcrossMissingReports() {
        var model=new Robust();
        var stats=Map.of(1,duel(12));
        update(model,false,stats);
        var before=model.history(1);
        update(model,true,Map.of());
        assertEquals(before,model.history(1));
        var restart=new Robust();
        restart.restore(1,model.history(1));
        var actual=update(restart,false,stats);
        assertTrue(restart.history(1).risk()>=.8);
        assertEquals(update(new Robust(),false,Map.of()),actual);
        update(restart,false,Map.of(1,duel(6)));
        assertEquals(0,restart.history(1).streak());
        assertTrue(restart.history(1).risk()>0);
        assertTrue(restart.history(1).risk()<.8);
    }

    @Test void corroborationAndSampleSizeAffectConfidence() {
        var good=new Robust();
        var bad=new Robust();
        update(good,true,Map.of(1,duel(11)));
        update(bad,false,Map.of(1,duel(11)));
        assertTrue(good.history(1).risk()<bad.history(1).risk());
        assertTrue(Robust.effective(Role.DUELIST,12)>Robust.effective(Role.OBJECTIVE,12));
        assertEquals(16,Robust.effective(Role.SUPPORT,100));
        // A large surprise saturates both roles at the same per-game cap.
        var strong=new Stats(Role.SUPPORT,null,new Performance.Score(9,12),null);
        var clipped=update(new Robust(),true,Map.of(1,duel(9),2,strong));
        assertEquals(clipped.get(1).mean(),clipped.get(2).mean());
        var support=new Stats(Role.SUPPORT,null,new Performance.Score(7,12),null);
        var result=update(new Robust(),true,Map.of(1,duel(7),2,support));
        assertTrue(result.get(1).mean()>result.get(2).mean());
        assertTrue(result.get(1).uncertainty()<result.get(2).uncertainty());
    }

    @Test void correctionLimitsInflationAndLeavesAbsentPlayersUntouched() {
        var base=update(new Robust(),true,Map.of());
        var single=update(new Robust(),true,Map.of(1,duel(8)));
        var both=update(new Robust(),true,Map.of(1,duel(8),2,duel(8)));
        assertTrue(both.get(1).mean()<single.get(1).mean());
        assertEquals(base.get(3),both.get(3));
        assertEquals(base.get(4),both.get(4));
        assertEquals(base,update(new Robust(),true,Map.of(1,new Stats(Role.SUPPORT,null,null,null))));
        for (Rating r:both.values()) assertTrue(Math.abs(r.mean()-prior.mean())<=115);
    }

    @Test void validationPrecedesRosterAndPlayerChanges() {
        var model=new Robust();
        var roster=new Competitive();
        assertThrows(IllegalArgumentException.class,()->model.finish(roster,game,true,id->prior,
                Map.of(9,duel(12)),new HashSet<>()));
        assertNull(roster.history(a));
        assertEquals(0,model.history(9).risk());
    }

    @Test void pairedSchedulesAreDeterministic() {
        var first=new Season(121,100,Season.Mode.MIXED,true).run(20);
        assertEquals(first,new Season(121,100,Season.Mode.MIXED,true).run(20));
        var control=new Season(121,100,Season.Mode.MIXED).run(20).getFirst().split(",");
        var candidate=first.getFirst().split(",");
        assertEquals("P10_MIXED",candidate[2]);
        for(int i:new int[]{4,6,17}) assertEquals(control[i],candidate[i]);
    }
}
