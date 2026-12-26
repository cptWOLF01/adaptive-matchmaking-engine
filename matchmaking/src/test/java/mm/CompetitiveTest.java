package mm;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static mm.Engine.*;

class CompetitiveTest {
    private final Rating stable = new Rating(1400,60);
    private final Rating provisional = new Rating(1500,260);
    private final Player one = new Player(1,stable,25), two = new Player(2,provisional,25);
    private final Party duo = new Party(0,List.of(one,two));
    private final Match game = new Match(List.of(duo),List.of(new Party(0,List.of(
            new Player(3,stable,30),new Player(4,stable,30)))),.5);

    @Test void projectionAccountsForPartyAndLatencyWithoutRewritingPriors(){
        var model=new Competitive();
        var projected=model.project(duo);
        assertEquals(duo.strength()+20,projected.strength(),1e-9);
        var solo=new Party(0,List.of(new Player(9,stable,80)));
        assertEquals(stable.mean()-20,model.project(solo).strength(),1e-9);
        assertEquals(1400,one.rating().mean());
        assertEquals(60,projected.members().getFirst().rating().uncertainty());
    }

    @Test void recurringWinsReduceSharedCreditAndConservePoints() {
        Competitive model=new Competitive();
        double first=0;
        for (int i=0;i<10;i++) {
            var ratings=model.finish(game,true,id->id==2?provisional:stable);
            assertEquals(5700,ratings.values().stream().mapToDouble(Rating::mean).sum(),1e-8);
            double gain=ratings.get(1).mean()-stable.mean();
            if (i==0) first=gain;
            else assertTrue(gain>0 && gain<first);
        }
        assertEquals(18,model.repeats()); // Both duos repeated nine times.
        assertTrue(model.project(new Party(0,List.of(two,one))).strength()>duo.strength());
        Party solo=new Party(0,List.of(one));
        assertEquals(solo,model.project(solo));
    }

    @Test void inactivityRelaxesConfidenceWithoutChangingSkill() {
        Rating r=new Rating(1400,60,4,30);
        assertEquals(r,Competitive.returning(r,13));
        Rating back=Competitive.returning(r,21);
        assertEquals(r.mean(),back.mean());
        assertTrue(back.uncertainty()>60);
        assertFalse(back.accelerating());
    }

    @Test void optimizerCanExchangeDuoForTwoSolos() {
        var queue=new ArrayList<>(List.of(duo));
        for (int id=3;id<=10;id++) queue.add(new Party(0,List.of(new Player(id,stable,30))));
        var match=competitive(queue,10,5,100).getFirst();
        assertTrue(match.a().contains(duo));
        for (var team:List.of(match.a(),match.b()))
            assertEquals(5,team.stream().mapToInt(p->p.members().size()).sum());
        assertEquals(match,competitive(queue,10,5,100).getFirst());
    }
}

