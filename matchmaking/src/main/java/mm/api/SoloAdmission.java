package mm.api;

import jakarta.annotation.PreDestroy;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;
import mm.Engine.Player;
import mm.Engine.Rating;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static mm.api.MatchApi.*;
import static org.springframework.http.HttpStatus.*;

/** Coalesce independent HTTP requests without combining players into parties. */
@Component
class SoloAdmission {
    private record Entry(Member member, UUID ticket, CompletableFuture<Ticket> reply) {}
    private final BlockingQueue<Entry> incoming = new ArrayBlockingQueue<>(512);
    private final java.util.concurrent.atomic.AtomicInteger outstanding = new java.util.concurrent.atomic.AtomicInteger();
    private final ExecutorService writers = Executors.newFixedThreadPool(2);
    private final JdbcTemplate db;
    private final QueueIndex index;
    private final TransactionTemplate tx;
    private volatile boolean closed;

    SoloAdmission(JdbcTemplate db, QueueIndex index, TransactionTemplate tx) {
        this.db = db;
        this.index = index;
        this.tx = tx;
        for (int i = 0; i < 2; i++) writers.submit(this::consume);
    }

    Ticket submit(Member member) {
        Entry entry = new Entry(member, UUID.randomUUID(), new CompletableFuture<>());
        outstanding.incrementAndGet();
        try {
            if (closed || !incoming.offer(entry) || (closed && incoming.remove(entry)))
                throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Queue admission busy");
            return entry.reply.join();
        } catch (CompletionException failure) {
            if (failure.getCause() instanceof RuntimeException error) throw error;
            throw failure;
        } finally {
            outstanding.decrementAndGet();
        }
    }

    // A gateway can send independent players in one request. The caller owns the transaction.
    List<Ticket> submitGroup(List<Member> members) {
        var entries = members.stream()
                .map(m -> new Entry(m, UUID.randomUUID(), new CompletableFuture<>())).toList();
        var result = insert(entries);
        for (var e : entries) {
            if (!result.containsKey(e.ticket)) throw new ResponseStatusException(NOT_FOUND, "Unknown player");
            if (result.get(e.ticket) == null) throw new ResponseStatusException(CONFLICT, "Player already assigned");
        }
        return entries.stream().map(e -> result.get(e.ticket)).toList();
    }

    private void consume() {
        while (!closed || !incoming.isEmpty()) {
            var entries = new ArrayList<Entry>(128);
            try {
                Entry first=incoming.poll(100,TimeUnit.MILLISECONDS);
                if (first==null) continue;
                entries.add(first);
                // Only linger when other transactions have enough pending
                // requests to benefit from coalescing. Sparse traffic can
                // wake the writer immediately with the next arrival.
                if (outstanding.get()>=16 && incoming.size()<8) {
                    TimeUnit.MILLISECONDS.sleep(3);
                } else if (incoming.isEmpty()) {
                    Entry next=incoming.poll(1,TimeUnit.MILLISECONDS);
                    if (next!=null) entries.add(next);
                }
                incoming.drainTo(entries, 128-entries.size());
                var result = tx.execute(status -> insert(entries));
                // Never acknowledge a ticket before the transaction commits.
                for (Entry e : entries) {
                    Ticket ticket = result.get(e.ticket);
                    if (ticket != null) e.reply.complete(ticket);
                    else e.reply.completeExceptionally(new ResponseStatusException(
                            result.containsKey(e.ticket) ? CONFLICT : NOT_FOUND, "Player unavailable"));
                }
            } catch (InterruptedException stop) {
                entries.forEach(e -> e.reply.completeExceptionally(new ResponseStatusException(SERVICE_UNAVAILABLE)));
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException failure) {
                entries.forEach(e -> e.reply.completeExceptionally(failure));
            }
        }
    }

    private Map<UUID, Ticket> insert(List<Entry> entries) {
        Map<Integer,Entry> unique = new TreeMap<>();
        Map<UUID,Ticket> result = new HashMap<>();
        for (Entry e : entries)
            if (unique.putIfAbsent(e.member.id(), e) != null) result.put(e.ticket, null);
        long joined = System.currentTimeMillis();
        List<UUID> accepted = new ArrayList<>();
        // Admission only looks up a bounded list of IDs, even in a large population.
        db.execute("set local enable_seqscan=off; set local enable_mergejoin=off; set local jit=off");
        db.query("""
            with existing as materialized (
                -- Reuse the locked tuple in this statement only. Existing but
                -- unavailable IDs must still return a conflict, not a 404.
                select i.*,p.ctid as location from
                    unnest(?::int[],?::int[],?::uuid[]) as i(id,ping,ticket)
                    join players p using(id)
                order by p.id for update of p
            ), assigned as (
                update players p set ticket=i.ticket, ping=i.ping, joined=?
                from existing i where p.ctid=i.location and p.ticket is null and p.active_game is null
                returning p.id,p.ticket,p.rating,p.uncertainty,p.ping,p.joined,p.evidence,p.calibration_games
            ), tickets as (
                insert into queue_tickets(id,joined,attempted,solo_id,ping,rating,uncertainty,evidence,calibration_games)
                select ticket,joined,0,id,ping,rating,uncertainty,evidence,calibration_games from assigned
            )
            select i.id,a.ticket,a.rating,a.uncertainty,a.ping,a.evidence,a.calibration_games
            from existing i left join assigned a using(id)
            """, rs -> {
                int id = rs.getInt(1);
                UUID ticket = rs.getObject(2, UUID.class);
                if (ticket == null) {
                    result.put(unique.get(id).ticket, null);
                } else {
                    Player p = new Player(id, new Rating(rs.getDouble(3),rs.getDouble(4),
                            rs.getDouble(6),rs.getInt(7)),rs.getInt(5));
                    accepted.add(ticket);
                    result.put(ticket,new Ticket(ticket,joined,List.of(p)));
                }
            }, unique.keySet().stream().map(String::valueOf).collect(Collectors.joining(",", "{", "}")),
               unique.values().stream().map(e -> e.member.ping().toString()).collect(Collectors.joining(",", "{", "}")),
               unique.values().stream().map(e -> e.ticket.toString()).collect(Collectors.joining(",", "{", "}")), joined);
        if (!accepted.isEmpty()) index.addAll(accepted,joined);
        return result;
    }

    @PreDestroy void shutdown() {
        closed = true;
        writers.shutdown();
        try {
            if (writers.awaitTermination(10,TimeUnit.SECONDS)) return;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        writers.shutdownNow();
        Entry entry;
        while ((entry = incoming.poll()) != null)
            entry.reply.completeExceptionally(new ResponseStatusException(SERVICE_UNAVAILABLE));
    }
}
