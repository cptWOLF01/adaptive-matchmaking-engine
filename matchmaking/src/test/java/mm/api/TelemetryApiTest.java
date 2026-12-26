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

@SpringBootTest(properties={"mm.worker.enabled=false","mm.telemetry.key=local-integration-test"})
@AutoConfigureMockMvc
@EnabledIfSystemProperty(named="backend",matches="true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TelemetryApiTest {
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

    @Test void authenticatedPartialFeedAndRetriesRetainRawRatingsAndRosterHistory() throws Exception {
        var members=new ArrayList<MatchApi.Member>();
        for(int i=0;i<10;i++) members.add(new MatchApi.Member(api.createPlayer().id(),80));
        int id=members.getFirst().id();
        for(int round=1;round<=2;round++) {
            var prior=api.player(id).rating();
            api.enqueue(members.subList(0,5));
            api.enqueue(members.subList(5,10));
            var game=api.find(UUID.randomUUID());
            var side=java.util.stream.Stream.concat(game.teams().a().stream(),game.teams().b().stream());
            assertEquals(prior,side.flatMap(p->p.members().stream()).filter(p->p.id()==id)
                    .findFirst().orElseThrow().rating());
            String url="/api/matches/"+game.id();
            http.perform(put(url+"/result?winner=A")).andExpect(status().isForbidden());
            http.perform(put(url+"/telemetry?winner=A").contentType("application/json").content("{}"))
                    .andExpect(status().isForbidden());
            String data="{\"role\":\"SUPPORT\",\"assists\":{\"wins\":9,\"attempts\":12}}";
            http.perform(put(url+"/telemetry?winner=A").header("X-Game-Key","local-integration-test")
                    .contentType("application/json").content("{\"-1\":"+data+"}"))
                    .andExpect(status().isBadRequest());
            assertEquals(game.id(),api.player(id).activeGame());
            for(int i=0;i<2;i++)
                http.perform(put(url+"/telemetry?winner=A").header("X-Game-Key","local-integration-test")
                        .contentType("application/json").content("{\""+id+"\":"+data+"}"))
                        .andExpect(status().isOk());
            assertEquals(round,api.player(id).rating().games());
            assertEquals(2,db.queryForObject("select count(*) from party_history where games=?",Integer.class,round));
            assertEquals(round,db.queryForObject("select count(*) from games where telemetry is not null",Integer.class));
            Collections.reverse(members.subList(0,5));
        }
    }
}
