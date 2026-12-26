package mm.api;

import mm.Engine.*;
import mm.FairTeams;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FairTeamsTest {
    @Test void equalPartySizesCannotOverrideSkillLimits(){
        var high=new Party(0,List.of(new Player(1,new Rating(1880,80),40),new Player(2,new Rating(1880,80),40)));
        var low=new Party(0,List.of(new Player(3,new Rating(1080,80),40),new Player(4,new Rating(1080,80),40)));
        var base=new Match(List.of(high,low,party(5)),List.of(party(6),party(7),party(8),party(9),party(10)),.5);
        assertSame(base,FairTeams.propose(base).candidate());
    }
    @Test void unavoidableSoloExposureDoesNotBreakFullStack(){
        var base=new Match(List.of(party(1,2,3,4,5)),List.of(party(6),party(7),party(8),party(9),party(10)),.6);
        assertSame(base,FairTeams.propose(base).candidate());
    }
    Party party(int... ids){
        return new Party(0,Arrays.stream(ids).mapToObj(i->new Player(i,new Rating(1500,100),40)).toList());
    }
    @Test void shadowCanaryAndKillSwitch(){
        var base=new Match(List.of(party(1,2),party(3,4),party(5)),
                List.of(party(6),party(7),party(8),party(9),party(10)),.52);
        var id=UUID.randomUUID();
        var shadow=Competition.plan(id,new Competition.Policy(1,1,0),base,0);
        assertSame(base,shadow.live());
        assertTrue(shadow.trial().changed());
        assertEquals(0,shadow.trial().after());
        var policy=new Competition.Policy(1,2,5);
        var live=Competition.plan(id,policy,base,4).live();
        assertEquals(.5,live.probability(),1e-9);
        for(var team:List.of(live.a(),live.b())){
            assertEquals(5,team.stream().mapToInt(p->p.members().size()).sum());
            assertEquals(1,team.stream().filter(p->p.members().size()==2).count());
        }
        assertSame(base,Competition.plan(id,policy,base,5).live());
        assertNull(Competition.plan(id,new Competition.Policy(1,3,-1),base,0).trial());
        assertFalse(FairTeams.propose(live).changed());
    }
}
