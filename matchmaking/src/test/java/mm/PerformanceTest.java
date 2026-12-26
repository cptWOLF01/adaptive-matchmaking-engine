package mm;

import java.util.*;
import static mm.Engine.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PerformanceTest {
    private final Rating prior=new Rating(1500,260);
    private final Party duo=new Party(0,List.of(new Player(1,prior,20),new Player(2,prior,20)));
    private final Party rivals=new Party(0,List.of(new Player(3,prior,20),new Player(4,prior,20)));
    private final Match game=new Match(List.of(duo),List.of(rivals),.5);

    @Test void separatesPartnersAndBoundsSingleGame() {
        var updated=Performance.finish(new Competitive(),game,true,id->prior,Map.of(
                1,new Performance.Score(12,12),2,new Performance.Score(0,12)));
        assertTrue(updated.get(1).mean()>1500);
        assertTrue(updated.get(2).mean()<1500);
        assertTrue(updated.get(1).uncertainty()<260);
        for (var r:updated.values()) assertTrue(Math.abs(r.mean()-1500)<=85);
    }

    @Test void invalidScoresDoNotAdvanceHistoryAndMissingScoresFallBack() {
        var model=new Competitive();
        assertThrows(IllegalArgumentException.class,()->new Performance.Score(2,1));
        assertThrows(IllegalArgumentException.class,()->new Performance.Score(0,0));
        assertThrows(IllegalArgumentException.class,()->Performance.finish(model,game,false,
                id->prior,Map.of(9,new Performance.Score(2,4))));
        assertEquals(new Competitive().finish(game,false,id->prior),
                Performance.finish(model,game,false,id->prior,Map.of()));
        assertEquals(0,model.repeats());
    }
}
