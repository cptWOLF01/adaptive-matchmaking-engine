package mm;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static mm.Telemetry.*;

class TelemetryTest {
    @Test void persistentPerfectReportsFallBackUntilOrdinaryEvidenceArrives() {
        var history=new HashMap<Integer,Integer>();
        var perfect=Map.of(1,new Stats(Role.DUELIST,new Performance.Score(12,12),null,null));
        assertFalse(normalize(perfect,history).isEmpty());
        assertFalse(normalize(perfect,history).isEmpty());
        normalize(Map.of(),history);
        assertTrue(normalize(perfect,history).isEmpty());
        assertTrue(normalize(perfect,history).isEmpty());
        var ordinary=Map.of(1,new Stats(Role.DUELIST,new Performance.Score(8,12),null,null));
        assertFalse(normalize(ordinary,history).isEmpty());
        assertEquals(0,history.get(1));
        assertFalse(normalize(perfect,history).isEmpty());
    }

    @Test void selectsOnlyRoleRelevantOpportunities() {
        var d=new Performance.Score(8,12);
        var s=new Performance.Score(6,12);
        var o=new Performance.Score(4,12);
        var scores=normalize(Map.of(1,new Stats(Role.DUELIST,d,s,o),
                2,new Stats(Role.SUPPORT,d,s,o),3,new Stats(Role.OBJECTIVE,d,s,o)));
        assertEquals(Map.of(1,d,2,s,3,o),scores);
    }

    @Test void dropsSparseAndExcessiveSamplesAndDampensExtremeClaims() {
        var scores=normalize(Map.of(
                1,new Stats(Role.DUELIST,new Performance.Score(1,2),null,null),
                2,new Stats(Role.SUPPORT,null,new Performance.Score(500,500),null),
                3,new Stats(Role.OBJECTIVE,null,null,new Performance.Score(12,12)),
                4,new Stats(Role.DUELIST,null,null,null)));
        assertEquals(Map.of(3,new Performance.Score(5,6)),scores);
        assertThrows(IllegalArgumentException.class,()->normalize(Map.of(1,new Stats(null,null,null,null))));
    }
}
