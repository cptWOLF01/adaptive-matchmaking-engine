package mm.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;
import mm.Engine.Match;
import mm.Integrity;
import mm.Integrity.*;
import mm.Telemetry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Component
@DependsOnDatabaseInitialization
@ConditionalOnProperty(name="mm.integrity.enabled",havingValue="true")
final class IntegrityStore {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    enum Decision { DISMISSED, ESCALATED }
    record Review(UUID game,Decision decision,String note) {}
    record Entry(int playerId,UUID latestGame,Instant updatedAt,boolean pending,Assessment assessment) {}
    record Audit(Review review,Instant reviewedAt,Assessment assessment) {}

    IntegrityStore(JdbcTemplate db,ObjectMapper json){
        this.db=db;
        this.json=json;
        db.queryForList("select p.history,r.assessment from integrity_profiles p,integrity_reviews r limit 0");
    }

    private <T> T decode(String value,Class<T> type){
        try {return json.readValue(value,type);}
        catch(JsonProcessingException e){throw new IllegalStateException("Invalid integrity record",e);}
    }

    // Called only inside MatchApi's result transaction, after locking and
    // validating the game. An acknowledged replay never reaches this method.
    void record(UUID game,Match match,boolean aWon,Map<Integer,Telemetry.Stats> stats){
        var events=Integrity.observe(game,match,aWon,stats);
        var histories=new HashMap<Integer,List<Event>>();
        db.query("""
            select player_id,history from integrity_profiles where player_id=any(?::integer[])
            order by player_id for update
            """,(RowCallbackHandler)rs->histories.put(rs.getInt(1),
                new ArrayList<>(Arrays.asList(decode(rs.getString(2),Event[].class)))),
                new SqlArrayValue("integer",events.keySet().toArray()));
        var rows=new ArrayList<Map<String,Object>>();
        events.forEach((id,event)->{
            var history=histories.computeIfAbsent(id,k->new ArrayList<>());
            if(history.size()>=Integrity.WINDOW)history.removeFirst();
            history.add(event);
            var assessment=Integrity.evaluate(history);
            rows.add(Map.of("id",id,"history",history,"assessment",assessment,"score",assessment.score()));
        });
        try {
            int written=db.update("""
                insert into integrity_profiles(player_id,latest_game,history,assessment,score,pending)
                select id,?,history,assessment,score,score>=?
                from jsonb_to_recordset(?::jsonb) x(id int,history jsonb,assessment jsonb,score int)
                on conflict(player_id) do update set latest_game=excluded.latest_game,
                    history=excluded.history,assessment=excluded.assessment,score=excluded.score,
                    pending=excluded.pending and (integrity_profiles.pending or
                        integrity_profiles.assessment->'signals' <> excluded.assessment->'signals'),
                    updated_at=now()
                """,game,Integrity.REVIEW,json.writeValueAsString(rows));
            if(written!=events.size())throw new IllegalStateException("Missing integrity updates");
        }catch(JsonProcessingException e){throw new IllegalStateException(e);}
    }

    private Entry entry(java.sql.ResultSet rs,int row) throws java.sql.SQLException{
        return new Entry(rs.getInt("player_id"),rs.getObject("latest_game",UUID.class),
            rs.getTimestamp("updated_at").toInstant(),rs.getBoolean("pending"),
            decode(rs.getString("assessment"),Assessment.class));
    }

    List<Entry> pending(int after,int limit){
        if(after<0||limit<1||limit>100)throw new ResponseStatusException(BAD_REQUEST);
        return db.query("""
            select player_id,latest_game,updated_at,pending,assessment from integrity_profiles
            where pending and player_id>? order by player_id limit ?
            """,this::entry,after,limit);
    }

    Entry get(int id,boolean lock){
        return db.query("select player_id,latest_game,updated_at,pending,assessment from integrity_profiles where player_id=?"+
            (lock?" for update":""),this::entry,id).stream().findFirst()
            .orElseThrow(()->new ResponseStatusException(NOT_FOUND,"No integrity history"));
    }

    List<Audit> audit(int id){
        return db.query("""
            select game_id,decision,note,reviewed_at,assessment from integrity_reviews
            where player_id=? order by reviewed_at desc,game_id limit 50
            """,(rs,n)->new Audit(new Review(rs.getObject(1,UUID.class),Decision.valueOf(rs.getString(2)),
                    rs.getString(3)),rs.getTimestamp(4).toInstant(),decode(rs.getString(5),Assessment.class)),id);
    }

    void review(int id,Review review){
        if(review==null||review.game==null||review.decision==null||review.note==null||
            review.note.isBlank()||review.note.length()>500||review.note.indexOf(0)>=0)
            throw new ResponseStatusException(BAD_REQUEST,"Supply game, decision and a note of at most 500 characters");
        var latest=get(id,true);
        var saved=db.query("""
            select decision,note from integrity_reviews where player_id=? and game_id=?
            """,(rs,n)->new Review(review.game,Decision.valueOf(rs.getString(1)),rs.getString(2)),id,review.game);
        if(saved.contains(review))return;
        if(!latest.pending||!latest.latestGame.equals(review.game)||!saved.isEmpty())
            throw new ResponseStatusException(CONFLICT,"Refresh the case before reviewing");
        db.update("""
            insert into integrity_reviews(player_id,game_id,decision,note,assessment)
            select player_id,latest_game,?,?,assessment from integrity_profiles where player_id=?
            """,review.decision.name(),review.note,id);
        db.update("update integrity_profiles set pending=false where player_id=?",id);
    }
}
