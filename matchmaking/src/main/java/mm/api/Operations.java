package mm.api;

import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(name="mm.regional.enabled",havingValue="true")
final class Operations {
    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    Operations(JdbcTemplate db,StringRedisTemplate redis){this.db=db;this.redis=redis;}

    @GetMapping("/internal/metrics")
    Map<String,Object> snapshot(){
        long start=System.nanoTime();
        var data=db.queryForMap("""
            select (select count(*) from queue_tickets) tickets,
                (select greatest(0,extract(epoch from clock_timestamp())::bigint-min(joined)/1000)
                    from queue_tickets) oldest,
                (select count(*) from games where finished_at is null) active,
                (select count(*) from games where finished_at>=now()-interval '1 minute') completed,
                (select count(*) from pg_stat_activity where datname=current_database()) connections,
                current_setting('max_connections')::int capacity
            """);
        data.put("sites",db.queryForList("""
            select site,count(*) matches,round(avg(average_ping)) mean_ms,
                percentile_disc(0.95) within group(order by worst_ping) p95_ms
            from games where created_at>=now()-interval '5 minutes' and site is not null group by site order by site
            """));
        data.put("dbMs",(System.nanoTime()-start)/1_000_000);
        try{data.put("redis","PONG".equals(redis.execute((RedisCallback<String>)c->c.ping())));}
        catch(org.springframework.dao.DataAccessException e){data.put("redis",false);}
        return data;
    }
}
