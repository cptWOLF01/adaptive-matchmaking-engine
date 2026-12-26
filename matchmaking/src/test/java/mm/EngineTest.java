package mm;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static mm.Engine.*;

class EngineTest {
    @Test void repeatedSurprisesTriggerBoundedTemporaryAcceleration() {
        var r = new Rating(1000,260);
        for (int i=0;i<4;i++) {
            r = r.update(Policy.ADAPTIVE,.5,5);
            assertFalse(r.accelerating());
        }
        var boosted = r.update(Policy.ADAPTIVE,.5,5);
        assertTrue(boosted.accelerating());
        assertTrue(boosted.mean() > r.update(Policy.UNASSISTED,.5,5).mean());
        assertTrue(boosted.mean() - r.mean() <= 115);
        assertEquals(5, boosted.games());
        var loss = boosted.update(Policy.ADAPTIVE,-.5,5);
        assertFalse(loss.update(Policy.ADAPTIVE,-.5,5).accelerating());
        assertEquals(boosted.update(Policy.UNASSISTED,-.5,5).mean(), loss.mean());
    }

    @Test void establishedPlayersRequireStrongerEvidence() {
        assertFalse(new Rating(1100,60,2,10).accelerating());
        assertTrue(new Rating(1100,60,3.6,10).accelerating());
        assertFalse(new Rating(1700,260,2,10).accelerating());
        assertTrue(new Rating(1700,260,3.2,10).accelerating());
    }

    @Test void isolatedUpsetExpectedWinsAndAlternatingResultsStayNormal() {
        var start = new Rating(1200,260);
        assertFalse(start.update(Policy.ADAPTIVE,1,5).accelerating());
        for (boolean alternating : List.of(true,false)) {
            var r = start;
            for (int i=0;i<50;i++) {
                r = r.update(Policy.ADAPTIVE,alternating ? (i%2==0 ? .5 : -.5) : .05,5);
                assertFalse(r.accelerating());
            }
        }
        assertThrows(IllegalArgumentException.class, () -> new Rating(1500,260,Double.NaN,3));
    }
    @Test void equalSizeSwapReducesGapWithoutChangingRoster() {
        var queue = List.of(solo(1,1500), solo(2,1510), solo(3,1520), solo(4,1540));
        var game = match(queue, 0, 2, 100, Policy.ADAPTIVE).getFirst();
        double gap = game.a().stream().mapToDouble(Party::strength).average().orElseThrow()
                - game.b().stream().mapToDouble(Party::strength).average().orElseThrow();
        assertEquals(5, Math.abs(gap), 1e-10);
        assertTrue(Math.abs(game.probability()-.5) < probability(5)-.5);
        var all = new ArrayList<>(game.a());
        all.addAll(game.b());
        assertEquals(4, all.size());
        assertTrue(all.containsAll(queue));
    }

    @Test void uncertaintyReducesConfidenceWithoutChangingStoredSkill() {
        var player = new Player(10, new Rating(1800,260), 40);
        var party = new Party(0,List.of(player));
        var queue = List.of(party, solo(11,1500));
        var old = match(queue, 5, 1, 100, Policy.PREVIOUS).getFirst();
        var current = match(queue, 5, 1, 100, Policy.ADAPTIVE).getFirst();
        assertTrue(current.probability() > .5 && current.probability() < old.probability());
        assertEquals(1800,player.rating().mean());
        assertEquals(1800,party.estimate(false));
        assertEquals(1800,solo(10,1800).estimate(true));
    }

    @Test void sameMeanTeamsShareUncertaintyWhenPossible() {
        var queue = new ArrayList<Party>();
        for (int i=0;i<4;i++)
            queue.add(new Party(0,List.of(new Player(i,new Rating(1500,i%2==0?260:60),40))));
        var match = match(queue,0,2,100,Policy.ADAPTIVE).getFirst();
        for (var team : List.of(match.a(),match.b()))
            assertEquals(320,team.stream().mapToDouble(Party::uncertainty).sum());
        assertEquals(.5,match.probability());
    }

    @Test void provisionalUpdatesAreFasterAndSymmetric() {
        var r = new Rating(1500,260);
        var win = r.update(Policy.ADAPTIVE,.25,5);
        var loss = r.update(Policy.ADAPTIVE,-.25,5);
        assertTrue(win.mean() > r.update(Policy.PREVIOUS,.25,5).mean());
        assertEquals(3000,win.mean()+loss.mean(),1e-10);
        assertEquals(1565,r.update(Policy.ADAPTIVE,1,5).mean());
    }

    @Test void teamOutcomeCarriesLessIndividualEvidence() {
        var start = new Rating(1500, 100);
        var solo = start.update(Policy.ADAPTIVE, .5, 1);
        var team = start.update(Policy.ADAPTIVE, .5, 5);
        assertTrue(team.mean() > 1500 && team.mean() < solo.mean());
        assertTrue(team.uncertainty() > solo.uncertainty());
        assertThrows(IllegalArgumentException.class, () -> start.update(Policy.ADAPTIVE, .5, 0));
    }

    Player player(int id, double mean) {
        return new Player(id, new Rating(mean, 100), 40);
    }

    Party solo(int id, double mean) {
        return new Party(0, List.of(player(id, mean)));
    }

    @Test void hardLimitsApplyEvenAfterLongWait() {
        var queue = List.of(solo(1, 1500), new Party(0, List.of(new Player(2, new Rating(1500, 50), 101))),
                new Party(501, List.of(player(3, 1500))));
        for (Policy policy : Policy.values())
            assertTrue(match(queue, 500, 1, 100, policy).isEmpty());
    }

    @Test void preservesPartyAndDoesNotReusePlayers() {
        var duo = new Party(0, List.of(player(1, 1480), player(2, 1480)));
        var queue = List.of(duo, solo(3,1500), solo(4,1500), solo(5,1500));
        for (Policy policy : Policy.values()) {
            var games = match(queue, 0, 2, 100, policy);
            assertEquals(1, games.size());
            assertEquals(List.of(duo), games.getFirst().a());
            assertEquals(2, games.getFirst().b().size());
            assertEquals(.5, games.getFirst().probability());
        }
    }

    @Test void rejectsDuplicateIds() {
        assertThrows(IllegalArgumentException.class, () ->
                match(List.of(solo(1, 1000), solo(1, 1200)), 0, 1, 100, Policy.FIFO));
    }

    @Test void adaptiveWindowWidens() {
        var queue = List.of(solo(1, 1000), solo(2, 1500));
        assertTrue(match(queue, 0, 1, 100, Policy.ADAPTIVE).isEmpty());
        assertEquals(1, match(queue, 20, 1, 100, Policy.ADAPTIVE).size());
    }

    @Test void eloChoosesNearestOpponent() {
        var queue = List.of(solo(1,1500), solo(2,1000), solo(3,1510));
        assertEquals(List.of(queue.get(2)), match(queue, 0, 1, 100, Policy.ELO).getFirst().b());
    }

    @Test void uncertainUpdatesAreLargerButBounded() {
        var next = new Rating(1500, 300).update(Policy.ADAPTIVE, 1);
        assertEquals(1565, next.mean());
        assertTrue(next.uncertainty() < 300);
        assertTrue(new Rating(1500, 40).update(Policy.ADAPTIVE, 1).mean() < next.mean());
    }

    @Test void replayIsDeterministic() {
        for (Policy policy : Policy.values()) {
            String result = Benchmark.run(42, 60, policy, false);
            assertEquals(result, Benchmark.run(42, 60, policy, false));
            assertTrue(result.endsWith("duplicates=0"));
        }
    }
}
