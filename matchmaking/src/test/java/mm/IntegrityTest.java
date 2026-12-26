package mm;

import java.util.*;
import static mm.Engine.*;
import static mm.Integrity.*;
import static mm.Integrity.Kind.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class IntegrityTest {
    Player player(int id){return new Player(id,new Rating(1500,260),30);}
    Telemetry.Stats stats(int wins){
        return new Telemetry.Stats(Telemetry.Role.DUELIST,new Performance.Score(wins,10),null,null);
    }
    Map<Integer,Event> game(int i,boolean won,int wins,boolean duo){
        var a=new ArrayList<Party>();
        var b=new ArrayList<Party>();
        if(duo)a.add(new Party(0,List.of(player(1),player(2))));
        else for(int j=1;j<=2;j++)a.add(new Party(0,List.of(player(j))));
        b.add(new Party(0,List.of(player(10))));
        for(int j=0;j<4;j++){
            if(j<3)a.add(new Party(0,List.of(player(100+i*10+j))));
            b.add(new Party(0,List.of(player(500+i*10+j))));
        }
        return observe(UUID.randomUUID(),new Match(a,b,.5),won,
                Map.of(1,stats(wins),2,stats(8),10,stats(won?1:6)));
    }
    @Test void earlyWinsNeedSoloEvidenceAndDiverseOpponents(){
        var games=new ArrayList<Event>();
        for(int i=0;i<6;i++)games.add(game(i,true,8,false).get(1));
        assertEquals(0,evaluate(games.subList(0,5)).score());
        assertEquals(SMURF,evaluate(games).signals().getFirst().kind());
        assertEquals(0,evaluate(Collections.nCopies(6,games.getFirst())).score());
        for(int i=0;i<24;i++)games.add(game(i,true,8,false).get(100+i*10));
        assertEquals(new Assessment(0,24,0,List.of()),evaluate(games));
    }
    @Test void repeatedPremadeDisparityIdentifiesBothSides(){
        var weak=new ArrayList<Event>();
        var strong=new ArrayList<Event>();
        var solo=new ArrayList<Event>();
        for(int i=0;i<4;i++){
            var pair=game(i,true,3,true);
            weak.add(pair.get(1));
            strong.add(pair.get(2));
            solo.add(game(i,true,3,false).get(1));
        }
        var signal=evaluate(weak).signals().getFirst();
        assertEquals(BOOST_RECIPIENT,signal.kind());
        assertEquals(2,signal.relatedPlayer());
        assertEquals(BOOST_PROVIDER,evaluate(strong).signals().getFirst().kind());
        assertEquals(0,evaluate(solo).score());
    }
    @Test void opposingPairNeedsCorroboration(){
        var alternating=new ArrayList<Event>();
        var oneWay=new ArrayList<Event>();
        for(int i=0;i<6;i++){
            alternating.add(game(i,i%2==0,i%2==0?6:1,false).get(1));
            oneWay.add(game(i,false,1,false).get(1));
        }
        var signal=evaluate(alternating).signals().getFirst();
        assertEquals(WIN_TRADING,signal.kind());
        assertEquals(10,signal.relatedPlayer());
        assertEquals(0,evaluate(oneWay).score());
    }
    @Test void declineNeedsBaselineAndCorrelatedEvidenceDoesNotStack(){
        var games=new ArrayList<Event>();
        for(int i=0;i<10;i++)games.add(game(i,false,i<5?5:1,false).get(1));
        assertEquals(0,evaluate(games.subList(5,10)).score());
        assertEquals(List.of(DERANKING,BEHAVIOR_CHANGE),evaluate(games).signals().stream().map(Signal::kind).toList());
        assertEquals(80,evaluate(games).score());
    }
}
