package mm.api;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import mm.Engine.Match;
import mm.FairTeams;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@DependsOnDatabaseInitialization
@ConditionalOnProperty(name="mm.competition.enabled",havingValue="true")
final class Competition {
    record Policy(int season,int revision,int percent){}
    record Plan(UUID id,int bucket,FairTeams.Trial trial,Match baseline,boolean applied){
        Match live(){return applied?trial.candidate():baseline;}
    }
    final JdbcTemplate db;
    Competition(JdbcTemplate db){
        this.db=db;
        policy(false);
    }
    Policy policy(boolean exclusive){
        return db.queryForObject("select season,revision,percent from competition_policy where singleton "+
                (exclusive?"for update":"for share"),(rs,n)->new Policy(rs.getInt(1),rs.getInt(2),rs.getInt(3)));
    }
    static Plan plan(UUID id,Policy policy,Match match,int bucket){
        var trial=policy.percent<0?null:FairTeams.propose(match);
        return new Plan(id,bucket,trial,match,trial!=null&&trial.changed()&&bucket<policy.percent);
    }
    Plan choose(UUID id,Policy policy,Match match){
        return plan(id,policy,match,ThreadLocalRandom.current().nextInt(100));
    }
    void save(Policy policy,List<Plan> plans){
        var rows=new ArrayList<Object[]>();
        for(var p:plans){
            var t=p.trial;
            rows.add(new Object[]{p.id,policy.season,policy.revision,p.bucket,p.applied,
                    t==null?null:t.before(),t==null?null:t.after(),Math.abs(p.baseline.probability()-.5),
                    t==null?null:Math.abs(t.candidate().probability()-.5)});
        }
        db.batchUpdate("""
            insert into ranked_matches(game,season,revision,bucket,applied,baseline,candidate,base_gap,candidate_gap)
            values(?,?,?,?,?,?,?,?,?)
            """,rows);
    }
    void finish(UUID game,Match match,boolean aWon){
        double error=(aWon?1:0)-match.probability();
        var seasons=db.queryForList("""
            update ranked_matches set finished=true,prediction_error=? where game=? and not finished returning season
            """,Integer.class,error*error,game);
        if(seasons.isEmpty())return; // Pre-upgrade games have no seasonal assignment.
        var rows=new ArrayList<Object[]>();
        for(boolean side:List.of(true,false)){
            boolean win=side==aWon;
            int delta=(int)Math.round(32*(side?error:-error));
            for(var party:side?match.a():match.b())for(var p:party.members())
                rows.add(new Object[]{seasons.getFirst(),p.id(),win?1:0,1000+2*delta,delta});
        }
        db.batchUpdate("""
            insert into standings(season,player,games,wins,points) values(?,?,1,?,?)
            on conflict(season,player) do update set games=standings.games+1,wins=standings.wins+excluded.wins,
            points=greatest(0,standings.points+?*(case when standings.games<5 then 2 else 1 end))
            """,rows);
    }
}
