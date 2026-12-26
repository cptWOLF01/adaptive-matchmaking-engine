package mm;

import java.util.*;
import java.util.function.IntFunction;
import static mm.Engine.*;

/** Aggregated individual contests against uniformly sampled opponents. */
public final class Performance {
    private Performance() {}

    public record Score(int wins, int attempts) {
        public Score {
            if (attempts<1 || attempts>10000 || wins<0 || wins>attempts)
                throw new IllegalArgumentException("Invalid performance counts");
        }
    }

    public static Map<Integer,Rating> finish(Competitive model, Match game, boolean aWon,
            IntFunction<Rating> raw, Map<Integer,Score> scores) {
        return finish(model,game,aWon,raw,scores,new HashSet<>());
    }

    static Map<Integer,Rating> finish(Competitive model, Match game, boolean aWon,
            IntFunction<Rating> raw, Map<Integer,Score> scores, Set<Integer> accelerated) {
        var a=players(game.a());
        var b=players(game.b());
        var ids=new HashSet<Integer>(a);
        ids.addAll(b);
        if (!ids.containsAll(scores.keySet()) || scores.values().stream().anyMatch(Objects::isNull))
            throw new IllegalArgumentException("Invalid score roster");
        var result=model.finish(game,aWon,raw);
        for (var side:List.of(a,b)) {
            var opponents=side==a?b:a;
            for (int id:side) {
                Score score=scores.get(id);
                if (score==null) continue;
                Rating prior=raw.apply(id);
                double expected=0, slope=0;
                for (int other:opponents) {
                    double p=probability(prior.mean()-raw.apply(other).mean());
                    expected+=p;
                    slope+=p*(1-p);
                }
                expected/=opponents.size();
                slope*=Math.log(10)/(400*opponents.size());
                result.put(id,observe(prior,result.get(id),score,expected,slope,id,accelerated));
            }
        }
        return result;
    }

    static List<Integer> players(List<Party> team) {
        return team.stream().flatMap(p->p.members().stream()).map(Player::id).toList();
    }

    private static Rating observe(Rating prior,Rating team,Score score,double expected,double slope,
                                  int id,Set<Integer> accelerated) {
        // Cap correlated encounters and retain a noise floor for role and opponent error.
        double n=Math.min(16,score.attempts);
        double error=score.wins/(double)score.attempts-expected;
        double variance=team.uncertainty()*team.uncertainty()+25;
        double noise=expected*(1-expected)/n+.0064;
        double gain=variance*slope/(noise+variance*slope*slope);
        double evidence=Math.clamp(.82*prior.evidence()+error*Math.sqrt(n),-5,5);
        boolean accelerating=new Rating(prior.mean(),team.uncertainty(),evidence,team.games()).accelerating();
        double limit=accelerating ? 115 : 85;
        double weight=n/(n+4);
        double delta=(1-weight)*(team.mean()-prior.mean())+weight*gain*error;
        if (accelerating && error>0 && delta>0) {
            accelerated.add(id);
            delta*=1.25;
        }
        double uncertainty=Math.sqrt(variance*(1-weight*gain*slope));
        // Preserve headroom for further correction after a clipped observation.
        if (Math.abs(delta)>limit) uncertainty=Math.max(uncertainty,prior.uncertainty()*.9);
        return new Rating(prior.mean()+Math.clamp(delta,-limit,limit),
                Math.clamp(uncertainty,25,350),evidence,team.games());
    }
}
