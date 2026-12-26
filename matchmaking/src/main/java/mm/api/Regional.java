package mm.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import mm.*;
import mm.Engine.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Component
@ConditionalOnProperty(name="mm.regional.enabled",havingValue="true")
final class Regional {
    record Probe(int id,Map<String,Integer> latency){}
    record Option(Match match,String site,int oldest,int worst,int total){}
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final List<String> sites;
    Regional(JdbcTemplate db,ObjectMapper json,@Value("${mm.sites:local}") String names){
        this.db=db;
        this.json=json;
        sites=List.of(names.split(",",-1));
        if(sites.size()>8||new HashSet<>(sites).size()!=sites.size()||
            sites.stream().anyMatch(s->!s.matches("[a-z][a-z0-9-]{0,23}")))
            throw new IllegalArgumentException("Configure 1-8 distinct sites");
    }
    List<MatchApi.Member> validate(List<Probe> probes){
        if(probes.isEmpty()||probes.size()>5)throw new ResponseStatusException(BAD_REQUEST);
        var common=new HashSet<>(sites);
        for(var p:probes){
            if(p==null||p.latency==null||!sites.containsAll(p.latency.keySet())||
                p.latency.values().stream().anyMatch(v->v==null||v<0||v>5000))
                throw new ResponseStatusException(BAD_REQUEST,"Invalid site measurements");
            common.removeIf(s->p.latency.getOrDefault(s,101)>100);
        }
        var site=common.stream().min(Comparator.<String>comparingInt(s->probes.stream()
                .mapToInt(p->p.latency.get(s)).max().orElseThrow()).thenComparing(s->s))
                .orElseThrow(()->new ResponseStatusException(BAD_REQUEST,"No common site within 100 ms"));
        return probes.stream().map(p->new MatchApi.Member(p.id,p.latency.get(site))).toList();
    }
    void attach(UUID ticket,List<Probe> probes){
        try{
            db.update("update queue_tickets set probes=?::jsonb where id=?",json.writeValueAsString(probes),ticket);
        }catch(JsonProcessingException ex){throw new IllegalStateException(ex);}
    }
    Map<String,Object> location(UUID game){
        return db.queryForList("select id,site,worst_ping,average_ping from games where id=? and site is not null",game)
                .stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND));
    }
    private static Option option(Match match,String site,int horizon){
        int oldest=horizon,worst=0,total=0;
        for(var team:List.of(match.a(),match.b()))for(var party:team){
            oldest=Math.min(oldest,party.joined());
            for(var p:party.members()){worst=Math.max(worst,p.ping());total+=p.ping();}
        }
        return new Option(match,site,oldest,worst,total);
    }
    void save(Map<UUID,Option> games){
        var values=new ArrayList<Object[]>();
        games.forEach((id,o)->values.add(new Object[]{o.site,o.worst,o.total/10.,id}));
        db.batchUpdate("update games set site=?,worst_ping=?,average_ping=? where id=?",values);
    }
    Map<Match,Option> select(List<Party> raw,Map<Party,UUID> owners,Map<Party,Party> originals,
                             Competitive model,int horizon,int limit){
        var probes=new HashMap<Integer,Map<String,Integer>>();
        db.query("select probes from queue_tickets where id=any(?::uuid[]) and probes is not null",
            (RowCallbackHandler)rs->{
                try{
                    for(var p:json.readValue(rs.getString(1),Probe[].class))probes.put(p.id,p.latency);
                }catch(JsonProcessingException ex){throw new IllegalStateException(ex);}
            },new SqlArrayValue("uuid",owners.values().toArray()));
        if(probes.isEmpty()){
            // Ordinary tickets already carry the correct home-site ping and raw rating.
            var pool=new ArrayList<Party>(raw.size());
            for(var party:raw){
                var projected=model.project(party);
                pool.add(projected);
                originals.put(projected,party);
            }
            var home=new LinkedHashMap<Match,Option>();
            for(var match:Engine.competitive(pool,horizon,5,100,limit))
                home.put(match,option(match,sites.getFirst(),horizon));
            return home;
        }
        var options=new ArrayList<Option>();
        // Ordinary tickets can only play at the first site. Skip unused site scans.
        var available=new HashSet<String>();
        available.add(sites.getFirst());
        for(var sample:probes.values())available.addAll(sample.keySet());
        for(String site:sites){
            if(!available.contains(site))continue;
            var pool=new ArrayList<Party>();
            for(var party:raw){
                var members=new ArrayList<Player>();
                for(var p:party.members()){
                    var map=probes.get(p.id());
                    int ping=map==null?(site.equals(sites.getFirst())?p.ping():101):map.getOrDefault(site,101);
                    if(ping>100)break;
                    members.add(new Player(p.id(),p.rating(),ping));
                }
                if(members.size()!=party.members().size())continue;
                var adjusted=new Party(party.joined(),members);
                var projected=model.project(adjusted);
                originals.put(projected,adjusted);
                owners.put(adjusted,owners.get(party));
                pool.add(projected);
            }
            if(pool.stream().mapToInt(p->p.members().size()).sum()<10)continue;
            for(var match:Engine.competitive(pool,horizon,5,100,limit)){
                options.add(option(match,site,horizon));
            }
        }
        options.sort(Comparator.comparingInt(Option::oldest).thenComparingInt(Option::worst)
                .thenComparingInt(Option::total).thenComparingDouble(o->Math.abs(.5-o.match.probability())));
        var chosen=new LinkedHashMap<Match,Option>();
        var used=new HashSet<UUID>();
        for(var o:options){
            var tickets=new ArrayList<UUID>();
            for(var team:List.of(o.match.a(),o.match.b()))for(var p:team)tickets.add(owners.get(originals.get(p)));
            if(!Collections.disjoint(used,tickets))continue;
            chosen.put(o.match,o);
            used.addAll(tickets);
            if(chosen.size()>=limit)break;
        }
        return chosen;
    }
}


