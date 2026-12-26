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

@SpringBootTest(properties={"mm.sites=east,west,central","mm.ranked.key=admin-test","mm.worker.enabled=false","mm.telemetry.key=game-test","mm.integrity.key=review-test"})
@ActiveProfiles("phase23")
@AutoConfigureMockMvc
@EnabledIfSystemProperty(named="backend",matches="true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RegionalApiTest {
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

    @Test void sharedSitesAndDurableSelection() throws Exception {
        var ordinary=new ArrayList<MatchApi.Member>();
        for(int i=0;i<10;i++)ordinary.add(new MatchApi.Member(api.createPlayer().id(),25+i));
        api.enqueueSolos(ordinary);
        var home=api.find(UUID.randomUUID());
        assertEquals("east",api.location(home.id()).get("site"));
        assertEquals(34,api.location(home.id()).get("worst_ping"));
        int last=ordinary.getLast().id();
        db.update("update players set active_game=null where id=?",last);
        assertThrows(IllegalStateException.class,()->api.telemetry(home.id(),MatchApi.Winner.A,"game-test",Map.of()));
        assertNull(api.game(home.id()).winner());
        assertEquals(0,db.queryForObject("select count(*) from standings",Integer.class));
        assertEquals(9,db.queryForObject("select count(*) from players where active_game=?",Integer.class,home.id()));
        db.update("update players set active_game=? where id=?",home.id(),last);
        var result=api.telemetry(home.id(),MatchApi.Winner.A,"game-test",Map.of());
        assertEquals(result,api.telemetry(home.id(),MatchApi.Winner.A,"game-test",Map.of()));
        assertEquals(10,db.queryForObject("select count(*) from standings where games=1",Integer.class));
        var ids=new ArrayList<Integer>();
        for(int i=0;i<10;i++)ids.add(api.createPlayer().id());
        var invalid=List.of(new Regional.Probe(ids.get(0),Map.of("east",40)),
                            new Regional.Probe(ids.get(1),Map.of("west",20)));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->api.regions(invalid));
        assertNull(api.player(ids.getFirst()).ticket());
        var a=new ArrayList<Regional.Probe>();
        var b=new ArrayList<Regional.Probe>();
        for(int i=0;i<10;i++){
            var probe=new Regional.Probe(ids.get(i),Map.of("east",i<5?10:88,"west",i<5?90:10,"central",45));
            (i<5?a:b).add(probe);
        }
        var first=api.regions(a);
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->api.regions(a));
        api.cancel(first.id());
        api.regions(a);
        api.regions(b);
        var id=UUID.randomUUID();
        var match=api.find(id);
        assertEquals(match,api.find(id));
        assertTrue(match.teams().a().stream().flatMap(p->p.members().stream()).allMatch(p->p.ping()==45));
        http.perform(get("/api/matches/"+id+"/location")).andExpect(status().isOk())
            .andExpect(jsonPath("$.site").value("central")).andExpect(jsonPath("$.worst_ping").value(45));
        http.perform(get("/internal/metrics")).andExpect(status().isOk()).andExpect(jsonPath("$.active").value(1))
            .andExpect(jsonPath("$.tickets").value(0)).andExpect(jsonPath("$.sites[0].p95_ms").value(45));
        http.perform(put("/api/matches/"+id+"/telemetry?winner=A").header("X-Game-Key","game-test")
            .contentType("application/json").content("{}")).andExpect(status().isOk());
        api.regions(a.stream().map(x->new Regional.Probe(x.id(),Map.of("east",20))).toList());
        api.regions(b.stream().map(x->new Regional.Probe(x.id(),Map.of("west",20))).toList());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->api.find(UUID.randomUUID()));
        assertEquals(2,api.queue().size());
    }
}

