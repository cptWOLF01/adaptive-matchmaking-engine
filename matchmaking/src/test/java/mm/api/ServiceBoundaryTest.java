package mm.api;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static mm.api.ServiceBoundary.Role.*;

class ServiceBoundaryTest {
    @Test void separateOwnershipAndRejectAmbiguousPaths() {
        assertEquals(ADMISSION,ServiceBoundary.owner("GET","/api/players/21"));
        assertEquals(ADMISSION,ServiceBoundary.owner("POST","/api/queue/solos"));
        assertEquals(WORKER,ServiceBoundary.owner("GET","/api/worker"));
        assertEquals(WORKER,ServiceBoundary.owner("PUT","/api/matches/ab-10"));
        assertEquals(RESULTS,ServiceBoundary.owner("GET","/api/matches/ab-10"));
        assertEquals(RESULTS,ServiceBoundary.owner("PUT","/api/matches/ab-10/telemetry"));
        assertNull(ServiceBoundary.owner("GET","/api/queue/../matches"));
        assertNull(ServiceBoundary.owner("GET","/api/matches/ab/other"));
        assertThrows(IllegalArgumentException.class,()->new ServiceHealth(null,null,RESULTS,"test"," "));
        assertThrows(IllegalArgumentException.class,()->new ServiceBoundary(ADMISSION,true));
        assertThrows(IllegalArgumentException.class,()->new ServiceBoundary(RESULTS,true));
        assertThrows(IllegalArgumentException.class,()->new ServiceBoundary(WORKER,false));
    }
}
