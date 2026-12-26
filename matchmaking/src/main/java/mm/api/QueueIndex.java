package mm.api;

import java.util.*;
import java.util.concurrent.*;
import jakarta.annotation.PreDestroy;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.stereotype.Component;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.slf4j.LoggerFactory;

@Component
class QueueIndex {
    private final String key;
    private volatile long retryAt;
    private long nextSweep;
    private long staleOffset;
    private UUID cursor;
    @Value("${mm.queue.async-removals:false}") private boolean asyncRemovals;
    private final ThreadPoolExecutor removals = new ThreadPoolExecutor(1,1,10,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32),Thread.ofPlatform().daemon().name("redis-cleanup").factory(),
            new ThreadPoolExecutor.CallerRunsPolicy());

    // The sorted set is a hint. A failed cache operation must never abort durable work.
    private boolean available() { return System.currentTimeMillis()>=retryAt; }
    private void unavailable(DataAccessException failure) {
        retryAt=System.currentTimeMillis()+5000;
        LoggerFactory.getLogger(QueueIndex.class).warn("Using PostgreSQL queue for five seconds ({})",
                failure.getClass().getSimpleName());
    }

    private void cached(Runnable action) {
        if (!available()) return;
        try { action.run(); }
        catch (DataAccessException failure) { unavailable(failure); }
    }

    // Run in the worker transaction. Row locks prevent resurrecting consumed tickets.
    synchronized void reconcile(JdbcTemplate db) {
        long now=System.currentTimeMillis();
        if (now<nextSweep || !available()) return;
        nextSweep=now+10000;
        var scores=new LinkedHashSet<TypedTuple<String>>();
        var ids=db.query("""
                select id,joined from queue_tickets where id > ? order by id
                limit 512 for update skip locked
                """,(rs,n)->{
                    UUID id=rs.getObject(1,UUID.class);
                    scores.add(TypedTuple.of(id.toString(),(double)rs.getLong(2)));
                    return id;
                },cursor==null?new UUID(0,0):cursor);
        cursor=ids.size()==512?ids.getLast():null;
        if (!scores.isEmpty()) cached(()->redis.opsForZSet().add(key,scores));
        if (!available()) return;
        // Ignore young entries that could belong to an uncommitted admission.
        Set<String> old;
        try { old=redis.opsForZSet().rangeByScore(key,0,now-60000,staleOffset,512); }
        catch (DataAccessException failure) { unavailable(failure); return; }
        if (old==null || old.isEmpty()) { staleOffset=0; return; }
        var stale=new HashSet<>(old);
        var valid=old.stream().filter(v->v.matches("[a-fA-F0-9]{8}(-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}")).toArray();
        stale.removeAll(db.queryForList("select id::text from queue_tickets where id=any(?::uuid[])",
                String.class,new org.springframework.jdbc.support.SqlArrayValue("uuid",valid)));
        if (!stale.isEmpty()) cached(()->redis.opsForZSet().remove(key,stale.toArray()));
        // Do not let 512 long-lived tickets hide stale entries later in the index.
        staleOffset=old.size()<512?0:staleOffset+old.size()-stale.size();
    }

    private final StringRedisTemplate redis;

    QueueIndex(StringRedisTemplate redis, @Value("${mm.queue-key:mm:5v5:tickets}") String key) {
        this.redis = redis;
        this.key = key;
    }

    void add(UUID ticket, long joined) {
        addAll(List.of(ticket), joined);
    }

    void addAll(List<UUID> tickets, long joined) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK)
                    cached(()->redis.opsForZSet().remove(key, tickets.stream().map(UUID::toString).toArray()));
            }
        });
        Set<TypedTuple<String>> scored = new HashSet<>();
        for (UUID ticket : tickets) scored.add(TypedTuple.of(ticket.toString(), (double) joined));
        cached(()->redis.opsForZSet().add(key, scored));
    }

    int batchTarget(int limit, int teamSlots) {
        // A cold or stale cache changes only the window size. Always probe PostgreSQL.
        if (!available()) return limit;
        long depth;
        try { depth=redis.opsForZSet().zCard(key); }
        catch (DataAccessException failure) { unavailable(failure); return limit; }
        return (int)Math.min(limit, Math.max(10, (depth + teamSlots - 1) / teamSlots));
    }

    void removeCommitted(Collection<UUID> tickets) {
        // Only remove tickets after the durable assignment commits. No cross-worker rebuilds.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) return;
                var ids=tickets.stream().map(UUID::toString).toArray(String[]::new);
                if (!asyncRemovals) cached(()->redis.opsForZSet().remove(key,(Object[])ids));
                else removals.execute(()->cached(()->removeBatch(ids)));
            }
        });
    }

    private void removeBatch(String[] ids) {
        if (ids.length<=256) {
            redis.opsForZSet().remove(key,(Object[])ids);
            return;
        }
        var codec=redis.getStringSerializer();
        var encoded=codec.serialize(key);
        redis.executePipelined((RedisCallback<Object>)connection->{
            for(int i=0;i<ids.length;i+=256) {
                byte[][] chunk=Arrays.stream(ids,i,Math.min(ids.length,i+256))
                        .map(codec::serialize).toArray(byte[][]::new);
                connection.zSetCommands().zRem(encoded,chunk);
            }
            return null;
        });
    }

    @PreDestroy void shutdown() {
        removals.shutdown();
        try { if (!removals.awaitTermination(5,TimeUnit.SECONDS)) removals.shutdownNow(); }
        catch (InterruptedException interrupted) {
            removals.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
