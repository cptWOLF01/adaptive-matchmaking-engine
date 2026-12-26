package mm;

import java.util.*;
import java.util.function.IntFunction;
import static mm.Engine.*;

/** Phase 10. One history per simulation or transaction, using only observed results. */
public final class Robust {
    private final boolean calibrated;
    public Robust() { this(false); }
    public Robust(boolean calibrated) { this.calibrated=calibrated; }
    public record History(int streak,double risk) {
        public History {
            if (streak<0 || streak>3 || !Double.isFinite(risk) || risk<0 || risk>1)
                throw new IllegalArgumentException("Invalid report history");
        }
    }
    private final Map<Integer,History> records=new HashMap<>();
    public void restore(int id,History history) { records.put(id,history); }
    public History history(int id) { return records.getOrDefault(id,new History(0,0)); }

    // Effective sample sizes reflect correlation between opportunities. Tunable priors.
    static double effective(Telemetry.Role role,int attempts) {
        double independent=switch(role) {
            case DUELIST -> 1;
            case SUPPORT -> .80;
            case OBJECTIVE -> .65;
        };
        return Math.min(16,attempts*independent);
    }

    public Map<Integer,Rating> finish(Competitive model,Match game,boolean aWon,IntFunction<Rating> raw,
                                      Map<Integer,Telemetry.Stats> stats,Set<Integer> accelerated) {
        var a=Performance.players(game.a());
        var b=Performance.players(game.b());
        var roster=new HashSet<>(a);
        roster.addAll(b);
        if (!roster.containsAll(stats.keySet())) throw new IllegalArgumentException("Unknown participant");
        for (var data:stats.values()) {
            if (data==null) throw new IllegalArgumentException("Missing stats");
            data.selected();
        }
        var result=model.finish(game,aWon,raw);
        var observed=new ArrayList<Integer>();
        var exposure=new HashMap<Integer,Double>();
        double excess=0;
        for (var side:List.of(a,b)) {
            var opponents=side==a?b:a;
            boolean won=(side==a)==aWon;
            if (calibrated) for (Party party:side==a?game.a():game.b()) {
                if (party.members().size()<2) continue;
                double repeats=Math.min(1,model.history(party).games()/5.);
                for (Player member:party.members()) {
                    var r=raw.apply(member.id());
                    double distance=0;
                    for (Player other:party.members()) {
                        var partner=raw.apply(other.id());
                        distance=Math.max(distance,Math.max(Math.abs(r.mean()-partner.mean())-150,
                                partner.uncertainty()-r.uncertainty()));
                    }
                    // Repeated mismatched parties give less independent evidence about
                    // established members. Apply the same discount to gains and losses.
                    double established=Math.clamp((100-r.uncertainty())/40,0,1);
                    exposure.put(member.id(),established*repeats*Math.min(1,distance/200));
                }
            }
            for (int id:side) {
                var data=stats.get(id);
                if (data==null) continue;
                var score=data.selected();
                if (score==null || score.attempts()<4 || score.attempts()>100) continue;
                Rating prior=raw.apply(id),team=result.get(id);
                double expectation=0,slope=0;
                for (int other:opponents) {
                    double p=probability(prior.mean()-raw.apply(other).mean());
                    expectation+=p;
                    slope+=p*(1-p);
                }
                expectation/=opponents.size();
                slope*=Math.log(10)/(400*opponents.size());
                var old=history(id);
                double rate=(double)score.wins()/score.attempts();
                int streak=rate==1 ? Math.min(3,old.streak+1) : 0;
                // Repeated extreme claims inconsistent with opponent difficulty and team
                // results lose influence. One ordinary game cannot reset accumulated risk.
                double surprise=Math.clamp((rate-expectation-.10)/.35,0,1);
                double risk=rate>=.90 ? Math.min(1,.94*old.risk+surprise*(won?.15:.42)
                        +(streak>=2?.20:0)) : .68*old.risk;
                // Keep isolated strong performances useful for provisional players.
                if (calibrated) {
                    double increment=surprise*(won?.12:.25)+(streak>=2?.55:0);
                    risk=rate>=.90 ? Math.min(1,.94*old.risk+increment) : .45*old.risk;
                }
                restore(id,new History(streak,risk));
                if (risk>=.80 || streak==3 && !won || calibrated && streak>=2) continue;
                double n=effective(data.role(),score.attempts());
                double trust=(1-risk)*(1-risk);
                if (calibrated) {
                    n=.75*Math.min(16,score.attempts())+.25*n;
                    trust=1-risk*risk;
                    // Perfect counts alone can be fabricated. Limit their individual
                    // influence until we see at least one non-perfect performance.
                    if (streak>0) trust*=won?.65:.20;
                }
                // Provisional ratings make contest expectations less reliable.
                // Soften both the expected rate and its derivative together.
                double noiseRate=calibrated ? .045+.075*Math.clamp((prior.uncertainty()-60)/100,0,1) : .045;
                double expected=noiseRate+(1-2*noiseRate)*expectation;
                slope*=1-2*noiseRate;
                double residual=rate-expected;
                double variance=team.uncertainty()*team.uncertainty()+25;
                double noise=expected*(1-expected)/n+.0064;
                double gain=variance*slope/(noise+variance*slope*slope);
                double weight=trust*n/(n+3);
                if (calibrated && prior.uncertainty()>80)
                    weight=trust*n/(n+1.5);
                double evidence=Math.clamp(.82*prior.evidence()+trust*residual*Math.sqrt(n),-5,5);
                double shift=(1-weight)*(team.mean()-prior.mean())+weight*gain*residual;
                boolean speed=trust>.55 && residual>0 && shift>0 &&
                        new Rating(prior.mean(),team.uncertainty(),evidence,team.games()).accelerating();
                if (speed) { accelerated.add(id); shift*=1.25; }
                double discount=.85*exposure.getOrDefault(id,0.);
                shift*=1-discount;
                double limit=speed?107:77;
                if (calibrated) limit=speed?111:100;
                double uncertainty=Math.sqrt(variance*(1-(1-discount)*weight*gain*slope));
                if (calibrated && Math.abs(residual)>.2 && prior.uncertainty()>65)
                    uncertainty=Math.max(uncertainty,.88*prior.uncertainty());
                if (Math.abs(shift)>limit) uncertainty=Math.max(uncertainty,prior.uncertainty()*.9);
                double mean=prior.mean()+Math.clamp(shift,-limit,limit);
                excess+=mean-team.mean();
                observed.add(id);
                result.put(id,new Rating(mean,Math.clamp(uncertainty,25,350),evidence,team.games()));
            }
        }
        // Preserve team-only updates and cap the per-player cost of a shared correction.
        if (observed.size()>=2) {
            double correction=Math.clamp(.85*excess/observed.size(),-8,8);
            for (int id:observed) {
                Rating r=result.get(id);
                result.put(id,new Rating(r.mean()-correction,r.uncertainty(),r.evidence(),r.games()));
            }
        }
        return result;
    }
}




