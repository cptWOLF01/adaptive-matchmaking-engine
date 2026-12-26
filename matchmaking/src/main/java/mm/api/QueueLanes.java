package mm.api;

import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Verify physical placement before ApplicationReadyEvent starts automatic workers. */
@Component
@DependsOnDatabaseInitialization
final class QueueLanes {
    QueueLanes(JdbcTemplate db, @Value("${mm.queue.lanes:1}") int lanes,
               @Value("${mm.shard.placement:}") String placement,
               @Value("${mm.queue-key:}") String key) {
        if (lanes==1 && placement.isEmpty()) return;
        if (lanes<2 || lanes>16 || Integer.bitCount(lanes)!=1)
            throw new IllegalArgumentException("Expected 2, 4, 8 or 16 queue lanes");
        boolean valid=Boolean.TRUE.equals(db.queryForObject("""
                select current_schema()::text=? and
                  exists(select from phase14_identity where placement=? and lanes=?) and
                  (select count(*) from pg_inherits where inhparent='queue_tickets'::regclass)=? and
                  not exists(
                    select from generate_series(0,?-1) as i
                    where not exists(select from pg_inherits
                      where inhparent='queue_tickets'::regclass
                        and inhrelid=to_regclass('queue_lane_'||i)))
                """,Boolean.class,key,UUID.fromString(placement),lanes,lanes,lanes));
        if (!valid) throw new IllegalStateException("Queue placement does not match this database");
    }

    static String table(int lane) {
        if (lane==-1) return "queue_tickets";
        if (lane<0 || lane>=16) throw new IllegalArgumentException("Invalid lane");
        return "queue_lane_"+lane;
    }

    // Every fourth scan spans the parent so incompatible prefixes and small
    // parties can meet across lanes. Every replica can cover all lanes.
    static int choose(int lanes,int worker,long pass) {
        if (lanes==1 || pass%4==3) return -1;
        return Math.floorMod(worker+pass-pass/4,lanes);
    }
}
