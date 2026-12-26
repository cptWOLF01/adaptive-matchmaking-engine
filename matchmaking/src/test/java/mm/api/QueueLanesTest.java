package mm.api;

import java.util.HashMap;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class QueueLanesTest {
    @Test void oneSurvivingWorkerCanServeEveryLane() {
        for (int lanes : new int[]{2,4,8,16}) {
            for (int slot=0; slot<16; slot++) {
                var seen=new HashMap<Integer,Integer>();
                for(int pass=0;pass<lanes*4;pass++){
                    int lane=QueueLanes.choose(lanes,slot,pass);
                    if(pass%4==3) assertEquals(-1,lane);
                    seen.merge(lane,1,Integer::sum);
                }
                assertEquals(lanes,seen.get(-1));
                for(int i=0;i<lanes;i++)assertEquals(3,seen.get(i));
            }
        }
    }
    @Test void legacyAndInvalidConfiguration() {
        assertEquals(-1,QueueLanes.choose(1,0,1));
        assertEquals("queue_tickets",QueueLanes.table(-1));
        assertThrows(IllegalArgumentException.class,()->QueueLanes.table(16));
        assertThrows(IllegalArgumentException.class,()->new QueueLanes(null,3,"",""));
        assertThrows(IllegalArgumentException.class,()->new QueueLanes(null,4,"",""));
    }
}
