package mm.api;

import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@ConditionalOnProperty(name="mm.competition.enabled",havingValue="true")
@RequestMapping("/api/ranked")
@Transactional
public class RankedApi {
    private final Competition store;
    private final byte[] key;
    RankedApi(Competition store,@Value("${mm.ranked.key:}") String secret,
              @Value("${mm.telemetry.key:}") String game,@Value("${mm.integrity.key:}") String review,
              @Value("${mm.role:ALL}") String role){
        if(game.isBlank()||(!role.equals("WORKER")&&(secret.isBlank()||secret.equals(game)||secret.equals(review))))
            throw new IllegalArgumentException("Separate game, integrity and ranked keys required");
        this.store=store;
        key=secret.getBytes(StandardCharsets.UTF_8);
    }
    private void authorize(String header){
        if(key.length==0||!MessageDigest.isEqual(key,header.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(FORBIDDEN);
    }
    @GetMapping("/seasons")
    public List<Map<String,Object>> seasons(){
        return store.db.queryForList("""
            select s.*, (select count(*) from ranked_matches m where m.season=s.id and not finished) outstanding
            from ranked_seasons s order by id desc
            """);
    }
    @PutMapping("/seasons")
    public Competition.Policy rotate(@RequestHeader(value="X-Ranked-Key",defaultValue="") String admin,
                                      @RequestParam("current") int current){
        authorize(admin);
        var p=store.policy(true);
        if(p.season()!=current)throw new ResponseStatusException(CONFLICT,"Refresh current season");
        store.db.update("update ranked_seasons set ended_at=clock_timestamp() where id=?",current);
        store.db.update("insert into ranked_seasons(id) values(?)",current+1);
        store.db.update("update competition_policy set season=? where singleton",current+1);
        return store.policy(false);
    }
    @GetMapping("/rollout")
    public Map<String,Object> stats(@RequestHeader(value="X-Ranked-Key",defaultValue="") String admin){
        authorize(admin);
        return Map.of("policy",store.policy(false),"history",store.db.queryForList("""
            select h.revision,h.percent,h.changed_at,m.applied,count(m.game) matches,
              count(*) filter(where m.finished) completed,
              count(*) filter(where candidate<baseline) improved,
              avg(baseline) baseline_penalty,avg(candidate) candidate_penalty,
              avg(base_gap) baseline_gap,avg(candidate_gap) candidate_gap,avg(prediction_error) brier
            from rollout_history h left join ranked_matches m using(revision)
            group by h.revision,m.applied order by h.revision desc,m.applied
            """));
    }
    @PutMapping("/rollout")
    public Competition.Policy change(@RequestHeader(value="X-Ranked-Key",defaultValue="") String admin,
                    @RequestParam("revision") int revision,@RequestParam("percent") int percent){
        authorize(admin);
        var p=store.policy(true);
        var stages=List.of(-1,0,5,25,50,100);
        if(!stages.contains(percent))throw new ResponseStatusException(BAD_REQUEST);
        if(p.revision()!=revision)throw new ResponseStatusException(CONFLICT,"Refresh revision");
        if(percent==p.percent())return p;
        if(percent>p.percent()){
            if(stages.indexOf(percent)!=stages.indexOf(p.percent())+1)
                throw new ResponseStatusException(CONFLICT,"Advance one stage at a time");
            if(percent>0){
                boolean ready=Boolean.TRUE.equals(store.db.queryForObject("""
                    select count(*)>=20 and avg(candidate_gap-base_gap)<=0.005
                    from ranked_matches where revision=? and finished and candidate<baseline and (applied or ?=0)
                    """,Boolean.class,revision,p.percent()));
                if(!ready)throw new ResponseStatusException(CONFLICT,"Need 20 improved completions and mean gap increase <=0.005");
            }
        }
        store.db.update("insert into rollout_history(revision,percent) values(?,?)",revision+1,percent);
        store.db.update("update competition_policy set revision=?,percent=? where singleton",revision+1,percent);
        return store.policy(false);
    }
    private static final String LADDER="""
        select player,games,wins,points,greatest(0,5-games) remaining,
          case when games<5 then 'PLACEMENT' when points>=1400 then 'DIAMOND'
               when points>=1200 then 'GOLD' when points>=1000 then 'SILVER' else 'BRONZE' end tier,
          case when games>=5 then rank() over(partition by games>=5 order by points desc) end position
        from standings where season=?
        """;
    @GetMapping("/leaderboard")
    public List<Map<String,Object>> leaderboard(@RequestParam("season") int season,
            @RequestParam(value="offset",defaultValue="0") int offset,
            @RequestParam(value="limit",defaultValue="25") int limit){
        if(offset<0||limit<1||limit>100)throw new ResponseStatusException(BAD_REQUEST);
        return store.db.queryForList(LADDER+" and games>=5 order by points desc,player limit ? offset ?",season,limit,offset);
    }
    @GetMapping("/players/{id}")
    public Map<String,Object> standing(@PathVariable("id") int id,@RequestParam("season") int season){
        return store.db.queryForList("select * from ("+LADDER+") ranked where player=?",season,id)
                .stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND));
    }
}
