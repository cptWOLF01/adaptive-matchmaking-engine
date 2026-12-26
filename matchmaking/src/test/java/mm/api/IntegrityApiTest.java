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

@SpringBootTest(properties={"mm.worker.enabled=false","mm.telemetry.key=game-test","mm.integrity.key=review-test"})
@ActiveProfiles("phase15")
@AutoConfigureMockMvc
@EnabledIfSystemProperty(named="backend",matches="true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class IntegrityApiTest {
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

    @Test void reviewLifecycle() throws Exception {
        assertThrows(IllegalArgumentException.class,()->new IntegrityApi(null,"same","same"));
        var members=new ArrayList<MatchApi.Member>();
        for(int i=0;i<10;i++) members.add(new MatchApi.Member(api.createPlayer().id(),80));
        int id=members.getFirst().id();
        String root="/api/integrity", path=root+"/"+id+"/reviews", key="X-Integrity-Key";
        String data="{\""+id+"\":{\"role\":\"DUELIST\",\"duels\":{\"wins\":10,\"attempts\":10}}}";
        http.perform(get(root)).andExpect(status().isForbidden());
        http.perform(get(root).header(key,"game-test")).andExpect(status().isForbidden());
        for(int round=1;round<=4;round++){
            api.enqueue(members.subList(0,5));
            api.enqueue(members.subList(5,10));
            var game=api.find(UUID.randomUUID());
            boolean onA=game.teams().a().stream().flatMap(p->p.members().stream()).anyMatch(p->p.id()==id);
            String url="/api/matches/"+game.id()+"/telemetry?winner="+(onA?"B":"A");
            if(round==4){
                db.execute("alter table integrity_profiles add constraint fail_write check(false) not valid");
                try {
                    assertThrows(jakarta.servlet.ServletException.class,()->http.perform(put(url)
                        .header("X-Game-Key","game-test").contentType("application/json").content(data)));
                    assertEquals(game.id(),api.player(id).activeGame());
                    assertEquals(3,api.player(id).rating().games());
                } finally {db.execute("alter table integrity_profiles drop constraint fail_write");}
            }
            for(int retry=0;retry<2;retry++)
                http.perform(put(url).header("X-Game-Key","game-test").contentType("application/json")
                        .content(data)).andExpect(status().isOk());
            assertEquals(10,db.queryForObject("select count(*) from integrity_profiles where jsonb_array_length(history)=?",Integer.class,round));
            http.perform(get(root).header(key,"review-test")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(round>=3?1:0));
            if(round!=3)continue;
            http.perform(get(root+"/"+id).header(key,"review-test")).andExpect(status().isOk())
                .andExpect(jsonPath("$.assessment.score").value(63))
                .andExpect(jsonPath("$.assessment.signals[0].kind").value("REPORT_ANOMALY"));
            String body="{\"game\":\""+game.id()+"\",\"decision\":\"DISMISSED\",\"note\":\"checked\"}";
            var rating=api.player(id).rating();
            for(var entry:List.of(Map.entry(body.replace(game.id().toString(),UUID.randomUUID().toString()),409),
                    Map.entry(body.replace("checked"," "),400),Map.entry(body,204),Map.entry(body,204),
                    Map.entry(body.replace("DISMISSED","ESCALATED"),409)))
                http.perform(put(path).header(key,"review-test").contentType("application/json")
                        .content(entry.getKey())).andExpect(status().is(entry.getValue()));
            assertEquals(rating,api.player(id).rating());
            http.perform(get(path).header(key,"review-test")).andExpect(jsonPath("$.length()").value(1));
            http.perform(get(root).header(key,"review-test")).andExpect(jsonPath("$.length()").value(0));
        }
    }
}
