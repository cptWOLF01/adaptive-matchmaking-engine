package mm.api;

import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"mm.ranked.key=admin-test","mm.worker.enabled=false","mm.telemetry.key=game-test","mm.integrity.key=review-test"})
@ActiveProfiles("phase20")
@AutoConfigureMockMvc
@EnabledIfSystemProperty(named="backend",matches="true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RankedApiTest {
    static final String schema="test_"+UUID.randomUUID().toString().replace("-","");
    @DynamicPropertySource static void isolate(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.hikari.connection-init-sql",()->
                "CREATE SCHEMA IF NOT EXISTS "+schema+"; SET search_path TO "+schema);
        properties.add("mm.queue-key",()->schema);
    }

    @Autowired MatchApi api;
    @Autowired MockMvc http;
    @Autowired JdbcTemplate db;
    @Autowired StringRedisTemplate redis;

    @AfterAll void clean() {
        redis.delete(schema);
        db.execute("DROP SCHEMA "+schema+" CASCADE");
    }

    @Test void seasonAndRollout() throws Exception {
        String root="/api/ranked", key="X-Ranked-Key", admin="admin-test", rollout=root+"/rollout";
        http.perform(get(rollout)).andExpect(status().isForbidden());
        http.perform(get(rollout).header(key,admin)).andExpect(jsonPath("$.policy.percent").value(0));
        http.perform(put(rollout+"?revision=1&percent=5").header(key,admin)).andExpect(status().isConflict());
        var members=new ArrayList<MatchApi.Member>();
        for(int i=0;i<10;i++)members.add(new MatchApi.Member(api.createPlayer().id(),40));
        int player=members.getFirst().id();
        for(int round=1;round<=5;round++){
            api.enqueue(members.subList(0,5));
            api.enqueue(members.subList(5,10));
            var game=api.find(UUID.randomUUID());
            if(round==5){
                http.perform(put(root+"/seasons?current=1").header(key,admin)).andExpect(jsonPath("$.season").value(2));
                http.perform(put(root+"/seasons?current=1").header(key,admin)).andExpect(status().isConflict());
            }
            var side=game.teams().a().stream().flatMap(p->p.members().stream()).anyMatch(p->p.id()==player);
            for(int retry=0;retry<2;retry++)
                http.perform(put("/api/matches/"+game.id()+"/telemetry?winner="+(side==(round%2==1)?"A":"B"))
                    .header("X-Game-Key","game-test").contentType("application/json").content("{}"))
                    .andExpect(status().isOk());
            http.perform(get(root+"/players/"+player+"?season=1")).andExpect(jsonPath("$.games").value(round))
                .andExpect(jsonPath("$.remaining").value(5-round));
            http.perform(get(root+"/leaderboard?season=1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(round<5?0:10));
        }
        http.perform(get(root+"/leaderboard?season=2")).andExpect(jsonPath("$.length()").value(0));
        http.perform(get(root+"/seasons")).andExpect(jsonPath("$[1].outstanding").value(0));
        http.perform(get(rollout).header(key,admin)).andExpect(jsonPath("$.history[0].completed").value(5));
        http.perform(put(rollout+"?revision=1&percent=-1").header(key,admin)).andExpect(jsonPath("$.revision").value(2));
        http.perform(put(rollout+"?revision=1&percent=0").header(key,admin)).andExpect(status().isConflict());
        http.perform(put(rollout+"?revision=2&percent=0").header(key,admin)).andExpect(status().isOk());
        db.execute("""
            with seed as (insert into games(id,snapshot) select gen_random_uuid(),'{}' from generate_series(1,20) returning id)
            insert into ranked_matches(game,season,revision,bucket,applied,baseline,candidate,base_gap,candidate_gap,finished)
            select id,2,3,50,false,10,0,.02,.01,true from seed
            """);
        http.perform(put(rollout+"?revision=3&percent=50").header(key,admin)).andExpect(status().isConflict());
        http.perform(put(rollout+"?revision=3&percent=5").header(key,admin)).andExpect(jsonPath("$.percent").value(5));
        http.perform(put(rollout+"?revision=4&percent=0").header(key,admin)).andExpect(status().isOk());
    }
}
