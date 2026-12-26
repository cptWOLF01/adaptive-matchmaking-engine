package mm.api;

import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import static mm.api.MatchApi.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "mm.worker.enabled=false")
@AutoConfigureMockMvc
@EnabledIfSystemProperty(named = "backend", matches = "true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BackendTest {
    private static final String schema = "test_" + UUID.randomUUID().toString().replace("-", "");

    @DynamicPropertySource
    static void isolate(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.hikari.connection-init-sql", () ->
                "CREATE SCHEMA IF NOT EXISTS " + schema + "; SET search_path TO " + schema);
        properties.add("mm.queue-key", () -> schema);
    }

    @Autowired MatchApi api;
    @Autowired MockMvc http;
    @Autowired StringRedisTemplate redis;
    @Autowired JdbcTemplate db;
    @Autowired org.springframework.transaction.support.TransactionTemplate transactions;

    @Test void pipelinedCleanupRequiresCommitAndPreservesOtherTickets() {
        String key=schema+"-async";
        var index=new QueueIndex(redis,key);
        org.springframework.test.util.ReflectionTestUtils.setField(index,"asyncRemovals",true);
        var ids=java.util.stream.Stream.generate(UUID::randomUUID).limit(257).toList();
        try {
            transactions.executeWithoutResult(status->index.addAll(ids,10));
            redis.opsForZSet().add(key,"other",1);
            transactions.executeWithoutResult(status->{
                index.removeCommitted(ids);
                status.setRollbackOnly();
            });
            assertEquals(258L,redis.opsForZSet().zCard(key));
            transactions.executeWithoutResult(status->{
                index.removeCommitted(ids);
                assertEquals(258L,redis.opsForZSet().zCard(key));
            });
            index.shutdown();
            assertEquals(Set.of("other"),redis.opsForZSet().range(key,0,-1));
        } finally {
            index.shutdown();
            redis.delete(key);
        }
    }
    @Autowired MatchWorker disabledWorker;

    @Test void trustedScoresRequireWholeRosterAndApplyOnce() {
        var members=new ArrayList<Member>();
        var scores=new HashMap<Integer,mm.Performance.Score>();
        for (int i=0;i<10;i++) {
            int id=api.createPlayer().id();
            members.add(new Member(id,30));
            scores.put(id,new mm.Performance.Score(6,12));
        }
        api.enqueueSolos(members);
        var game=api.find(UUID.randomUUID());
        int id=game.teams().b().getFirst().members().getFirst().id();
        scores.remove(id);
        assertThrows(IllegalArgumentException.class,()->api.trustedResult(game.id(),Winner.A,scores));
        assertEquals(game.id(),api.player(id).activeGame());
        double before=api.player(id).rating().mean();
        scores.put(id,new mm.Performance.Score(12,12));
        api.trustedResult(game.id(),Winner.A,scores);
        api.trustedResult(game.id(),Winner.A,scores);
        var after=api.player(id).rating();
        assertTrue(after.mean()>before);
        assertEquals(1,after.games());
    }

    @Test void evidenceSurvivesSoloPartyAndRepeatedResults() {
        var members = new ArrayList<Member>();
        for (int i=0;i<10;i++) members.add(new Member(api.createPlayer().id(),40));
        int tracked = members.getFirst().id();
        db.update("update players set rating=850 where id=?",tracked);
        for (int i=0;i<6;i++) {
            var prior = api.player(tracked).rating();
            int size = i%2+1;
            var ticket = api.enqueue(members.subList(0,size));
            assertEquals(prior,ticket.members().getFirst().rating());
            api.enqueueSolos(members.subList(size,10));
            var game = api.find(UUID.randomUUID());
            boolean inA = game.teams().a().stream().flatMap(p -> p.members().stream())
                    .anyMatch(p -> p.id()==tracked);
            var winner = inA ? Winner.A : Winner.B;
            api.result(game.id(),winner);
            api.result(game.id(),winner);
            assertEquals(i+1,api.player(tracked).rating().games());
        }
        assertTrue(api.player(tracked).accelerating());
    }

    @Test void gatewayBatchIsAtomicAndDoesNotCreateAParty() {
        var a = new Member(api.createPlayer().id(),20);
        var b = new Member(api.createPlayer().id(),35);
        var c = new Member(api.createPlayer().id(),50);
        var tickets = api.enqueueSolos(List.of(b,a));
        assertEquals(b.id(), tickets.getFirst().members().getFirst().id());
        assertNotEquals(tickets.getFirst().id(), tickets.getLast().id());
        assertThrows(ResponseStatusException.class, () -> api.enqueueSolos(List.of(c,a)));
        assertNull(api.player(c.id()).ticket());
        assertEquals(2L, redis.opsForZSet().zCard(schema));
        assertEquals(2,api.queue().size());
        tickets.forEach(t -> api.cancel(t.id()));
    }

    @Test void mixedSoloBatchDistinguishesMissingFromUnavailable() {
        var first = new Member(api.createPlayer().id(), 40);
        var second = new Member(api.createPlayer().id(), 45);
        var ticket = api.enqueue(List.of(first));
        var conflict = assertThrows(ResponseStatusException.class,
            () -> api.enqueueSolos(List.of(second, first)));
        assertEquals(409, conflict.getStatusCode().value());
        var missing = assertThrows(ResponseStatusException.class,
            () -> api.enqueueSolos(List.of(second, new Member(Integer.MAX_VALUE, 35))));
        assertEquals(404, missing.getStatusCode().value());
        assertEquals(1, api.queue().size());
        api.cancel(ticket.id());
        api.cancel(api.enqueue(List.of(second)).id());
    }

    @Test void concurrentSoloRequestsGetIndependentTickets() throws Exception {
        var ids = new ArrayList<Integer>();
        for (int i=0; i<16; i++) ids.add(api.createPlayer().id());
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var requests = new ArrayList<Future<Boolean>>();
            for (int id : ids) {
                for (int attempt=0; attempt<2; attempt++)
                    requests.add(pool.submit(() -> join(gate, List.of(new Member(id, 20)))));
            }
            gate.countDown();
            int successes = 0;
            for (var request : requests) if (request.get(15, TimeUnit.SECONDS)) successes++;
            assertEquals(ids.size(), successes);
        }
        var tickets = api.queue();
        assertEquals(16, tickets.size());
        for (var t : tickets) {
            assertEquals(1, t.members().size());
            assertTrue(ids.remove(Integer.valueOf(t.members().getFirst().id())));
            api.cancel(t.id());
        }
        assertTrue(ids.isEmpty());
        var missing = assertThrows(ResponseStatusException.class, () ->
                api.enqueue(List.of(new Member(-1, 50))));
        assertEquals(404, missing.getStatusCode().value());
    }

    @Test void overlappingPartiesHaveOnlyOneWinner() throws Exception {
        var a = new Member(api.createPlayer().id(), 25);
        var b = new Member(api.createPlayer().id(), 45);
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> join(gate, List.of(a, b)));
            var second = pool.submit(() -> join(gate, List.of(b, a)));
            gate.countDown();
            assertNotEquals(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
        }
        var ticket = api.player(a.id()).ticket();
        assertNotNull(ticket);
        assertEquals(ticket, api.player(b.id()).ticket());
        api.cancel(ticket);
    }

    private boolean join(CountDownLatch gate, List<Member> members) throws InterruptedException {
        gate.await();
        try {
            api.enqueue(members);
            return true;
        } catch (ResponseStatusException conflict) {
            assertEquals(409, conflict.getStatusCode().value());
            return false;
        }
    }

    @Test void workerBatchesAndRetriesWithoutReassigning() {
        var worker = new MatchWorker(api, true, 1000, 2);
        var ids = new HashSet<Integer>();
        for (int i = 0; i < 6; i++) {
            var party = new ArrayList<Member>();
            for (int j = 0; j < 5; j++) {
                int id = api.createPlayer().id();
                ids.add(id);
                party.add(new Member(id, 30));
            }
            api.enqueue(party);
            if (i == 0) {
                worker.tick();
                assertEquals(1, api.queue().size());
            }
        }
        disabledWorker.tick();
        assertEquals(6, api.queue().size());
        // Fail after the worker locks the tickets. No assignment should leak out.
        db.execute("alter table games add constraint simulate_failure check (false) not valid");
        try {
            worker.tick();
            assertEquals(1, worker.status().failedTicks());
            assertEquals(0, worker.status().matchesCreated());
            assertEquals(30, db.queryForObject("select count(*) from players where ticket is not null", Integer.class));
        } finally {
            db.execute("alter table games drop constraint simulate_failure");
        }
        worker.tick();
        assertEquals(2, worker.status().matchesCreated());
        assertEquals(2, api.queue().size());
        worker.tick();
        worker.tick();
        assertEquals(3, worker.status().matchesCreated());
        assertEquals(1, worker.status().failedTicks());
        assertTrue(api.queue().isEmpty());
        var active = api.history().stream().filter(g -> g.winner() == null).toList();
        assertEquals(3, active.size());
        for (var game : active) {
            for (var team : List.of(game.teams().a(), game.teams().b())) {
                assertEquals(1, team.size());
                for (var player : team.getFirst().members()) {
                    assertTrue(ids.remove(player.id()));
                    assertEquals(game.id(), api.player(player.id()).activeGame());
                }
            }
            api.result(game.id(), Winner.B);
        }
        assertTrue(ids.isEmpty());
    }

    @Test void legacyAndProjectedTicketsCanShareOneGame() {
        var members = new ArrayList<Member>();
        for (int i=0; i<10; i++) members.add(new Member(api.createPlayer().id(), 35));
        api.enqueueSolos(members);
        assertEquals(10, db.queryForObject("select count(solo_id) from queue_tickets", Integer.class));
        assertEquals(1, db.update("update queue_tickets set solo_id=null where solo_id=?", members.getFirst().id()));
        var game = api.find(UUID.randomUUID());
        for (var member : members) assertEquals(game.id(), api.player(member.id()).activeGame());
        assertTrue(api.queue().isEmpty());
        api.result(game.id(), Winner.A);
    }

    @AfterAll void clean() {
        redis.delete(schema);
        db.execute("DROP SCHEMA " + schema + " CASCADE");
    }

    @Test void parallelWorkersSkipLockedPartiesAndRespectCancellation() throws Exception {
        var tickets = new ArrayList<Ticket>();
        for (int i = 0; i < 6; i++) {
            var members = new ArrayList<Member>();
            for (int j=0; j<5; j++) members.add(new Member(api.createPlayer().id(), 25));
            tickets.add(api.enqueue(members));
        }
        // Simulate a different process holding two parties while a second worker runs.
        try (var connection = db.getDataSource().getConnection();
             var statement = connection.prepareStatement("select id from queue_tickets where id=? for update")) {
            connection.setAutoCommit(false);
            for (Ticket t : tickets.subList(0, 2)) {
                statement.setObject(1, t.id());
                statement.executeQuery().close();
            }
            try (var pool = Executors.newFixedThreadPool(2)) {
                var a = pool.submit(() -> api.runWorkerBatch(1));
                var b = pool.submit(() -> api.runWorkerBatch(1));
                try {
                    int matches = a.get(10, TimeUnit.SECONDS) + b.get(10, TimeUnit.SECONDS);
                    assertEquals(2, matches + api.runWorkerBatch(1));
                    assertEquals(2, api.queue().size());
                } finally {
                    connection.rollback();
                }
            }
        }
        api.cancel(tickets.getFirst().id());
        assertEquals(0, api.runWorkerBatch(2));
        api.cancel(tickets.get(1).id());
        for (var t : tickets.subList(2, 6)) {
            var id = api.player(t.members().getFirst().id()).activeGame();
            assertNotNull(id);
            for (var p : t.members()) assertEquals(id, api.player(p.id()).activeGame());
        }
        for (var g : api.history()) if (g.winner() == null) api.result(g.id(), Winner.A);
    }

    @Test void lifecycle() throws Exception {
        assertEquals(schema, db.queryForObject("select current_schema()", String.class));
        http.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/queue']").exists());
        http.perform(post("/api/queue").contentType("application/json")
                .content("[{\"id\":1,\"ping\":101}]")).andExpect(status().isBadRequest());
        List<Member> players = new ArrayList<>();
        for (int i = 0; i < 10; i++) players.add(new Member(api.createPlayer().id(), 40));
        var old = api.enqueue(players.subList(0, 2));
        assertThrows(ResponseStatusException.class, () -> api.enqueue(List.of(players.get(2), players.getFirst())));
        assertNull(api.player(players.get(2).id()).ticket());
        api.cancel(old.id());
        var duo = api.enqueue(players.subList(0, 2));
        api.cancel(old.id());
        assertEquals(duo.id(), api.player(players.getFirst().id()).ticket());
        for (Member p : players.subList(2, 10)) api.enqueue(List.of(p));
        redis.delete(schema);
        assertEquals(9, api.queue().size());

        var start = new CountDownLatch(1);
        Callable<Game> worker = () -> {
            start.await();
            try {
                return api.find(UUID.randomUUID());
            } catch (ResponseStatusException failure) {
                assertEquals(409, failure.getStatusCode().value());
                return null;
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(worker);
            var second = pool.submit(worker);
            start.countDown();
            var a = first.get(15, TimeUnit.SECONDS);
            var b = second.get(15, TimeUnit.SECONDS);
            assertNotEquals(a == null, b == null);
        }
        assertTrue(api.queue().isEmpty());
        assertEquals(1, api.history().stream().filter(g -> g.winner() == null).count());
        var game = api.history().getFirst();
        assertEquals(game, api.find(game.id()));
        for (var p : players) assertEquals(game.id(), api.player(p.id()).activeGame());
        assertThrows(ResponseStatusException.class, () -> api.enqueue(players.subList(0, 2)));
        int winner = game.teams().a().getFirst().members().getFirst().id();
        for (int i = 0; i < 2; i++)
            http.perform(put("/api/matches/{id}/result", game.id()).param("winner", "A"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.winner").value("A"));
        assertEquals(game.teams().a().getFirst().members().getFirst().rating()
                .update(mm.Engine.Policy.ADAPTIVE, 1 - game.teams().probability(), 5), api.player(winner).rating());
        http.perform(put("/api/matches/{id}/result", game.id()).param("winner", "B"))
                .andExpect(status().isConflict());
        for (var p : players) assertNull(api.player(p.id()).activeGame());
    }
}
