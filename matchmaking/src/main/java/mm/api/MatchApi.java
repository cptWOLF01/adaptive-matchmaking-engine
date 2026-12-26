package mm.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;
import mm.Engine;
import mm.Telemetry;
import mm.Robust;
import org.springframework.beans.factory.annotation.Value;
import mm.Competitive;
import mm.Performance;
import mm.Engine.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api")
@Transactional
public class MatchApi {
    private static final int SIZE = 5;
    private final JdbcTemplate db;
    private final QueueIndex index;
    private final RosterStore rosters;
    @Value("${mm.telemetry.key:}") private String serverKey;
    @Value("${mm.telemetry.robust:false}") private boolean robust;
    @Value("${mm.telemetry.calibrated:false}") private boolean calibrated;
    private boolean phase9() { return serverKey!=null && !serverKey.isBlank(); }
    private final ObjectMapper json;

    private final SoloAdmission solos;
    private final Optional<IntegrityStore> integrity;
    // Leave pool capacity for match workers and results during arrival spikes.
    private final java.util.concurrent.Semaphore admissions = new java.util.concurrent.Semaphore(4,true);
    private final TransactionTemplate tx;

    private final Competition competition;
    private final Regional regional;

    MatchApi(JdbcTemplate db, QueueIndex index, ObjectMapper json, SoloAdmission solos, TransactionTemplate tx,
             Optional<IntegrityStore> integrity, Optional<Competition> competition, Optional<Regional> regional) {
        this.regional=regional.orElse(null);
        this.competition=competition.orElse(null);
        this.integrity=integrity;
        this.db = db;
        this.rosters = new RosterStore(db);
        this.index = index;
        this.json = json;
        this.solos = solos;
        this.tx = tx;
    }

    public record Profile(int id, Rating rating, UUID ticket, UUID activeGame, boolean accelerating) {}
    private static Rating rating(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Rating(rs.getDouble("rating"), rs.getDouble("uncertainty"),
                rs.getDouble("evidence"), rs.getInt("calibration_games"));
    }
    public record Member(int id, Integer ping) {}
    public record Ticket(UUID id, long joinedMillis, List<Player> members) {}
    public enum Winner { A, B }
    public record Game(UUID id, Match teams, Winner winner, Instant created, Instant finished) {}

    @PostMapping("/players")
    @ResponseStatus(CREATED)
    public Profile createPlayer() {
        return player(db.queryForObject("insert into players default values returning id", Integer.class));
    }

    @GetMapping("/players/{id}")
    public Profile player(@PathVariable("id") int id) {
        return db.query("select * from players where id=?", (rs, n) -> {
            Rating r = rating(rs);
            return new Profile(id, r, rs.getObject("ticket", UUID.class),
                    rs.getObject("active_game", UUID.class), r.accelerating());
        }, id)
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Unknown player"));
    }

    @PostMapping("/queue/regions")
    @ResponseStatus(CREATED)
    public Ticket regions(@RequestBody List<Regional.Probe> probes){
        if(regional==null)throw new ResponseStatusException(NOT_FOUND);
        var members=regional.validate(probes);
        validateMembers(members);
        var ticket=enqueueParty(members);
        regional.attach(ticket.id,probes);
        return ticket;
    }

    @GetMapping("/matches/{id}/location")
    public Map<String,Object> location(@PathVariable("id") UUID id){
        if(regional==null)throw new ResponseStatusException(NOT_FOUND);
        return regional.location(id);
    }

    @PostMapping("/queue")
    @ResponseStatus(CREATED)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Ticket enqueue(@RequestBody List<Member> members) {
        if (members.isEmpty() || members.size() > SIZE)
            throw new ResponseStatusException(BAD_REQUEST, "Submit 1 to 5 players");
        validateMembers(members);
        if (members.size() == 1) return solos.submit(members.getFirst());
        return tx.execute(status -> enqueueParty(members));
    }

    @PostMapping("/queue/solos")
    @ResponseStatus(CREATED)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<Ticket> enqueueSolos(@RequestBody List<Member> members) {
        if (members.isEmpty() || members.size() > 64)
            throw new ResponseStatusException(BAD_REQUEST, "Submit 1 to 64 solo players");
        validateMembers(members);
        try {
            if (!admissions.tryAcquire(5,java.util.concurrent.TimeUnit.SECONDS))
                throw new ResponseStatusException(SERVICE_UNAVAILABLE,"Admission busy");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(SERVICE_UNAVAILABLE,"Admission interrupted");
        }
        try {
            return tx.execute(status -> solos.submitGroup(members));
        } finally {
            admissions.release();
        }
    }

    private void validateMembers(List<Member> members) {
        var seen = new HashSet<Integer>();
        for (Member m : members) {
            if (m == null || m.ping == null || m.ping < 0 || m.ping > 100 || !seen.add(m.id))
                throw new ResponseStatusException(BAD_REQUEST, "Use distinct players with ping between 0 and 100");
        }
    }

    private Ticket enqueueParty(List<Member> members) {
        // Lock overlapping parties in ID order. All members and the ticket commit together.
        UUID ticket = UUID.randomUUID();
        long joined = System.currentTimeMillis();
        var players = new ArrayList<Player>();
        for (Member m : members.stream().sorted(Comparator.comparingInt(Member::id)).toList()) {
            var updated = db.query("""
                    update players set ticket=?, joined=?, ping=?
                    where id=? and ticket is null and active_game is null
                    returning rating, uncertainty, evidence, calibration_games
                    """, (rs, n) -> new Player(m.id, rating(rs), m.ping),
                    ticket, joined, m.ping, m.id);
            if (updated.isEmpty()) {
                player(m.id); // Preserve 404 for missing players.
                throw new ResponseStatusException(CONFLICT, "Player already assigned");
            }
            players.add(updated.getFirst());
        }
        db.update("insert into queue_tickets(id,joined,attempted) values (?,?,0)", ticket, joined);
        index.add(ticket, joined);
        return new Ticket(ticket, joined, players);
    }

    @DeleteMapping("/queue/{ticket}")
    @ResponseStatus(NO_CONTENT)
    public void cancel(@PathVariable("ticket") UUID ticket) {
        // A worker holding this party's row either commits its assignment or rolls back first.
        if (db.update("delete from queue_tickets where id=?", ticket) == 0) return;
        db.update("update players set ticket=null, joined=null, ping=null where ticket=?", ticket);
        index.removeCommitted(List.of(ticket));
    }

    @GetMapping("/queue")
    public List<Ticket> queue() {
        return readQueue(0,-1);
    }

    private List<Ticket> readQueue(int window,int lane) {
        Map<UUID,Ticket> groups = new LinkedHashMap<>();
        var missing = new ArrayList<UUID>();
        if (window!=0) {
            String lock = window == Integer.MAX_VALUE ? "" : "skip locked";
            db.query("""
                    select id,joined,solo_id,ping,rating,uncertainty,evidence,calibration_games
                    from %s order by attempted,joined,id limit ? for update %s
                    """.formatted(QueueLanes.table(lane),lock),rs->{
                UUID id=rs.getObject(1,UUID.class);
                int solo=rs.getInt(3);
                boolean party=rs.wasNull();
                var members=new ArrayList<Player>(1);
                if (party) missing.add(id);
                else members.add(new Player(solo,rating(rs),rs.getInt(4)));
                groups.put(id,new Ticket(id,rs.getLong(2),members));
            },window);
            if (missing.isEmpty()) return List.copyOf(groups.values());
        }
        // Only multi-member and pre-migration tickets need a second read.
        String query="select id,ticket,joined,ping,rating,uncertainty,evidence,calibration_games from players where "+
                (window==0 ? "ticket is not null" : "ticket=any(?::uuid[])")+" order by joined,ticket,id";
        db.query(query, rs -> {
            UUID id = rs.getObject("ticket", UUID.class);
            long joined = rs.getLong("joined");
            Ticket ticket = groups.computeIfAbsent(id, k -> new Ticket(k, joined, new ArrayList<>()));
            ticket.members.add(new Player(rs.getInt("id"),
                    rating(rs), rs.getInt("ping")));
        }, window == 0 ? new Object[0] : new Object[]{uuidArray(missing)});
        return List.copyOf(groups.values());
    }

    private String encode(Match teams) {
        try {
            return json.writeValueAsString(teams);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private Match decode(String snapshot) {
        try {
            return json.readValue(snapshot, Match.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<Game> games(String clause, Object... args) {
        return db.query("select id,snapshot,winner,created_at,finished_at from games " + clause, (rs, n) -> {
            String winner = rs.getString("winner");
            var finished = rs.getTimestamp("finished_at");
            return new Game(rs.getObject("id", UUID.class), decode(rs.getString("snapshot")),
                    winner == null ? null : Winner.valueOf(winner), rs.getTimestamp("created_at").toInstant(),
                    finished == null ? null : finished.toInstant());
        }, args);
    }

    @GetMapping("/matches")
    public List<Game> history() {
        return games("order by created_at desc, id limit 50");
    }

    @GetMapping("/matches/{id}")
    public Game game(@PathVariable("id") UUID id) {
        return games("where id=?", id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Unknown match"));
    }

    @PutMapping("/matches/{id}")
    public Game find(@PathVariable("id") UUID id) {
        // Serialize retries for this request ID even before the game row exists.
        db.queryForObject("select pg_advisory_xact_lock(?)", Object.class,
                id.getMostSignificantBits() ^ id.getLeastSignificantBits());
        var existing = games("where id=?", id);
        if (!existing.isEmpty()) return existing.getFirst();
        createBatch(id, 1, Integer.MAX_VALUE,-1);
        return game(id);
    }

    public int runWorkerBatch(int limit) {
        return runWorkerBatch(limit,-1);
    }

    public int runWorkerBatch(int limit,int lane) {
        index.reconcile(db);
        int target = index.batchTarget(limit, SIZE * 2);
        return createBatch(null, target, target * SIZE * 2,lane);
    }

    private int createBatch(UUID requestedId, int limit, int window,int lane) {
        // Bound the database work before the 15 s JDBC read timeout so a
        // failed worker rolls back and releases its claims on the server.
        // Set the reservation plan and timeout together to avoid a second
        // network round trip for every successful batch.
        if (requestedId == null) db.execute("""
                set local statement_timeout='10s';
                set local enable_seqscan=off;
                set local enable_mergejoin=off;
                set local enable_hashjoin=off;
                set local jit=off
                """);
        var tickets = readQueue(window,lane);
        // The parent includes our own locks. Discard the first list so a
        // party can appear only once when topping up a sparse lane.
        if (lane>=0 && tickets.size()<2*SIZE &&
                tickets.stream().mapToInt(t->t.members.size()).sum()<2*SIZE)
            tickets=readQueue(window,-1);
        if (tickets.isEmpty() && requestedId == null) return 0;
        if(regional!=null&&requestedId==null&&tickets.size()<10&&
                tickets.stream().mapToInt(t->t.members.size()).sum()<10&&tickets.size()<window)return 0;
        Map<Party, UUID> owners = new HashMap<>();
        var parties = new ArrayList<Party>();
        long now = System.currentTimeMillis();
        int horizon = 3600;
        for (Ticket ticket : tickets) {
            int age = (int)Math.clamp((now - ticket.joinedMillis) / 1000, 0, horizon);
            Party party = new Party(horizon - age, ticket.members);
            parties.add(party);
            owners.put(party, ticket.id);
        }
        var originals=new IdentityHashMap<Party,Party>();
        Map<Match,Regional.Option> options=Map.of();
        if(regional!=null){
            options=regional.select(parties,owners,originals,rosters.load(parties),horizon,limit);
        }else if (phase9()) {
            var model=rosters.load(parties);
            parties.replaceAll(raw->{
                var projected=model.project(raw);
                originals.put(projected,raw);
                return projected;
            });
        }
        var matches = regional!=null?List.copyOf(options.keySet()):phase9() ? Engine.competitive(parties,horizon,SIZE,100,limit) : Engine.match(parties, horizon, SIZE, 100, Policy.ADAPTIVE, limit);
        if (requestedId != null && matches.isEmpty())
            throw new ResponseStatusException(CONFLICT, "No compatible match yet");
        Map<UUID,UUID> selected = new LinkedHashMap<>();
        var members=new ArrayList<Integer>();
        var memberTickets=new ArrayList<UUID>();
        var memberGames=new ArrayList<UUID>();
        Map<UUID,String> snapshots = new LinkedHashMap<>();
        var policy=competition==null||matches.isEmpty()?null:competition.policy(false);
        var plans=new ArrayList<Competition.Plan>();
        var locations=new HashMap<UUID,Regional.Option>();
        for (Match projected : matches) {
            UUID id = requestedId == null ? UUID.randomUUID() : requestedId;
            if(regional!=null)locations.put(id,options.get(projected));
            if(policy!=null){
                var plan=competition.choose(id,policy,projected);
                plans.add(plan);
                projected=plan.live();
            }
            Match teams=(regional!=null||phase9())?new Match(projected.a().stream().map(originals::get).toList(),
                    projected.b().stream().map(originals::get).toList(),projected.probability()):projected;
            snapshots.put(id, encode(teams));
            for (var team : List.of(teams.a(), teams.b())) {
                for (Party party : team) {
                    UUID ticket = owners.get(party);
                    selected.put(ticket, id);
                    for (Player player:party.members()) {
                        members.add(player.id());
                        memberTickets.add(ticket);
                        memberGames.add(id);
                    }
                }
            }
        }
        // Rotate unmatched parties so an incompatible prefix cannot hide later tickets.
        // Keep half a blocked window for overlap with the next one.
        if (tickets.size() == window) {
            var deferred = tickets.stream().map(Ticket::id).filter(t -> !selected.containsKey(t))
                    .limit(Math.max(1, window / 2)).toList();
            if (!deferred.isEmpty())
                db.update("update queue_tickets set attempted=? where id=any(?::uuid[])",
                        now, uuidArray(deferred));
        }
        if (matches.isEmpty()) return 0;
        index.removeCommitted(selected.keySet());
        // The returned counts guard against partial assignments.
        boolean complete = Boolean.TRUE.equals(db.queryForObject("""
                with saved as (
                    insert into games(id,snapshot,created_at)
                    select id,body,clock_timestamp() from unnest(?::uuid[],?::text[]) as games(id,body)
                    returning id
                ), assigned as (
                    update players p set ticket=null, joined=null, ping=null, active_game=a.game
                    from unnest(?::integer[],?::uuid[],?::uuid[]) a(player,ticket,game)
                    where p.id=a.player and p.ticket is not distinct from a.ticket
                      and p.active_game is null returning p.id
                ), removed as (
                    delete from queue_tickets where id=any(?::uuid[]) returning id
                )
                select (select count(*) from saved)=? and (select count(*) from assigned)=?
                    and (select count(*) from removed)=?
                """, Boolean.class, uuidArray(snapshots.keySet()),
                new org.springframework.jdbc.support.SqlArrayValue("text", snapshots.values().toArray()),
                new org.springframework.jdbc.support.SqlArrayValue("integer",members.toArray()),
                uuidArray(memberTickets),uuidArray(memberGames),uuidArray(selected.keySet()),
                matches.size(),2 * SIZE * matches.size(), selected.size()));
        if (!complete)
            throw new IllegalStateException("Incomplete reservation");
        if(regional!=null)regional.save(locations);
        if(policy!=null)competition.save(policy,plans);
        return matches.size();
    }


    private static String uuidArray(Collection<UUID> ids) {
        return ids.stream().map(UUID::toString).collect(java.util.stream.Collectors.joining(",", "{", "}"));
    }

    @PutMapping("/matches/{id}/result")
    public Game result(@PathVariable("id") UUID id, @RequestParam("winner") Winner winner) {
        if (phase9()) throw new ResponseStatusException(FORBIDDEN);
        return complete(id,winner,Map.of(),null);
    }

    @PutMapping("/matches/{id}/telemetry")
    public Game telemetry(@PathVariable("id") UUID id,@RequestParam("winner") Winner winner,
            @RequestHeader(value="X-Game-Key",defaultValue="") String key,
            @RequestBody Map<Integer,Telemetry.Stats> stats) {
        if (!phase9() || !java.security.MessageDigest.isEqual(
                serverKey.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                key.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
            throw new ResponseStatusException(FORBIDDEN);
        try {
            return complete(id,winner,Map.of(),stats);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(BAD_REQUEST,"Invalid telemetry",ex);
        }
    }

    // Internal game-server adapter only. Never accept player-supplied performance.
    public Game trustedResult(UUID id, Winner winner, Map<Integer,Performance.Score> scores) {
        return complete(id,winner,Map.copyOf(scores),null);
    }

    private Game complete(UUID id, Winner winner, Map<Integer,Performance.Score> scores,
                          Map<Integer,Telemetry.Stats> stats) {
        Game game = games("where id=? for update",id).stream().findFirst()
                .orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Unknown match"));
        if (game.winner == winner) return game;
        if (game.winner != null) throw new ResponseStatusException(CONFLICT, "Result already recorded");
        double error = (winner == Winner.A ? 1 : 0) - game.teams.probability();
        Map<Integer,Rating> changes=Map.of();
        var streaks=new HashMap<Integer,Integer>();
        Robust reliability=(robust || calibrated) && stats!=null ? new Robust(calibrated) : null;
        String telemetry=null;
        if (stats!=null || !scores.isEmpty()) {
            var raw=new HashMap<Integer,Rating>();
            for (var team:List.of(game.teams.a(),game.teams.b()))
                for (Party party:team)
                    for (Player p:party.members()) raw.put(p.id(),p.rating());
            if (stats!=null ? !raw.keySet().containsAll(stats.keySet()) : !scores.keySet().equals(raw.keySet()))
                throw new IllegalArgumentException("Expected one score for every participant");
            if (stats!=null) {
                db.query("select id,perfect_streak,report_risk from players where active_game=?",
                        (org.springframework.jdbc.core.RowCallbackHandler) rs->{
                            streaks.put(rs.getInt(1),rs.getInt(2));
                            if (reliability!=null)
                                reliability.restore(rs.getInt(1),new Robust.History(rs.getInt(2),rs.getDouble(3)));
                        },id);
                if (reliability==null) scores=Telemetry.normalize(stats,streaks);
            }
            var parties=new ArrayList<>(game.teams.a());
            parties.addAll(game.teams.b());
            var model=rosters.load(parties);
            changes=reliability==null ? Performance.finish(model,game.teams,winner==Winner.A,raw::get,scores)
                    : reliability.finish(model,game.teams,winner==Winner.A,raw::get,stats,new HashSet<>());
            rosters.save(model,parties);
            if (stats!=null) {
                try {
                    telemetry=json.writeValueAsString(stats);
                } catch (JsonProcessingException ex) { throw new IllegalStateException(ex); }
                integrity.ifPresent(store->store.record(id,game.teams,winner==Winner.A,stats));
            }
        }
        if(competition!=null)competition.finish(id,game.teams,winner==Winner.A);
        var rows=new ArrayList<Object[]>(2*SIZE);
        for(boolean left:List.of(true,false)){
            for(var party:left?game.teams.a():game.teams.b())for(var p:party.members()){
                var rating=changes.isEmpty()?p.rating().update(Policy.ADAPTIVE,left?error:-error,SIZE):changes.get(p.id());
                var history=reliability==null?null:reliability.history(p.id());
                rows.add(new Object[]{rating.mean(),rating.uncertainty(),rating.evidence(),rating.games(),
                    history==null?streaks.get(p.id()):Integer.valueOf(history.streak()),
                    history==null?null:history.risk(),p.id(),id});
            }
        }
        int[] counts=db.batchUpdate("""
            update players set rating=?,uncertainty=?,evidence=?,calibration_games=?,
                perfect_streak=coalesce(?::smallint,perfect_streak),
                report_risk=coalesce(?::double precision,report_risk),active_game=null
            where id=? and active_game=?
            """,rows);
        if(counts.length!=2*SIZE||Arrays.stream(counts).anyMatch(n->n!=1))
            throw new IllegalStateException("Player assignment changed");
        var finished=db.queryForObject("""
            update games set winner=?,finished_at=now(),telemetry=?::jsonb where id=? returning finished_at
            """,java.sql.Timestamp.class,winner.name(),telemetry,id);
        return new Game(id,game.teams,winner,game.created,finished.toInstant());
    }
}
