package mm;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SeasonTest {
    @Test void selectsOneRegionForEveryoneAndEnforcesCap() {
        assertEquals(1,Season.region(new int[][]{{20,71,140},{118,62,20}}));
        assertEquals(0,Season.region(new int[][]{{100,101,102}}));
        assertEquals(-1,Season.region(new int[][]{{25,101,110},{115,103,25}}));
    }

    @Test void inactivityRaisesUncertaintyAndFadesEvidenceWithoutGivingPoints() {
        var player = new Engine.Rating(1320,60,3.7,14);
        assertEquals(player,Season.returning(player,13));
        var back = Season.returning(player,20);
        assertEquals(player.mean(),back.mean());
        assertEquals(player.games(),back.games());
        assertTrue(back.uncertainty()>player.uncertainty());
        assertFalse(back.accelerating());
        assertEquals(300,Season.returning(player,1000).uncertainty());
    }

    @Test void partyLearningIsBoundedAndDoesNotFollowSoloPlayers() {
        assertEquals(0,Season.learn(45,.5,1));
        assertEquals(90,Season.learn(90,1,2));
        assertEquals(-60,Season.learn(-60,-1,3));
        assertTrue(Season.learn(10,-.5,2)<10);
    }

    @Test void replaysIdenticalArrivalsAndAccountsForEveryPlayer() {
        var expected = new Season(123,100,Season.Mode.EXPERIMENT).run(100);
        assertEquals(expected,new Season(123,100,Season.Mode.EXPERIMENT).run(100));
        assertEquals(3,expected.size());
        var reference=expected.getLast().split(",");
        assertTrue(Integer.parseInt(reference[20])>0);
        assertTrue(Integer.parseInt(reference[22])>0);
        assertTrue(Integer.parseInt(reference[28])>0);
        for (var mode : Season.Mode.values()) {
            var row=new Season(123,100,mode).run(100).getLast().split(",");
            assertEquals(Season.HEADER.split(",").length,row.length);
            for(int i:new int[]{4,6,17}) assertEquals(reference[i],row[i]);
            assertEquals(Integer.parseInt(row[4]),10*Integer.parseInt(row[5])
                    +Integer.parseInt(row[6])+Integer.parseInt(row[7]));
            assertTrue(Integer.parseInt(row[16])<=100);
            assertEquals(mode.learnParties(), Integer.parseInt(row[28])>0);
        }
    }
}
