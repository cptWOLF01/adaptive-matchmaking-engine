package mm;

import java.util.*;
import java.util.function.IntFunction;
import static mm.Engine.*;

/** Phase 10. One history per simulation or transaction, using only observed results. */
public final class Robust {
    // Simulation-local empirical prior. Only established pre-match snapshots
    // enter this mixture. Never pool the player being estimated with itself.
    private final Map<Integer,Double> anchors=new TreeMap<>();
    private record Encounter(double prior,Map<Integer,Double> rivals) {}
    private final Map<Integer,Encounter> previous=new HashMap<>();

    private double pooledPrior(int id, Rating r){
        if(r.games()!=0 || r.uncertainty()<150 || anchors.size()<20)return r.mean();
        double sum=0,weight=0;
        for(var entry:anchors.entrySet()){
            if(entry.getKey()==id)continue;
            double diff=entry.getValue()-r.mean();
            double w=Math.exp(-.5*Math.pow(diff/Math.hypot(120,r.uncertainty()),2));
            sum+=diff*w;
            weight+=w;
        }
        return r.mean()+Math.clamp(.45*sum/Math.max(weight,1e-9),-30,30);
    }

    // One-match lag smoother. Revisit the earlier opponent baseline as those
    // ratings resolve. Apply only the part retained by the current filter.
    private double smooth(int id,Rating r,List<Integer> rivals,IntFunction<Rating> raw){
        Map<Integer,Double> snapshot=new HashMap<>();
        for(int rival:rivals)snapshot.put(rival,raw.apply(rival).mean());
        Encounter last=previous.put(id,new Encounter(r.uncertainty(),snapshot));
        if(last==null || r.games()==0)return 0;
        double revision=0;
        for(var entry:last.rivals.entrySet())
            revision+=raw.apply(entry.getKey()).mean()-entry.getValue();
        double gain=Math.clamp(1-Math.pow(r.uncertainty()/Math.max(1,last.prior),2),0,.75);
        return Math.clamp(gain*revision/last.rivals.size(),-10,10);
    }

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

    // Two observation channels. Missing reports give weak prior evidence only.
    // Compare report likelihoods against pre-match opponents, discounting uncertain
    // players and excluding perfect claims from the shared noise estimate.
    private static double noisePosterior(Set<Integer> roster, Map<Integer,Telemetry.Stats> stats,
            List<Integer> a,List<Integer> b,IntFunction<Rating> raw){
        double logOdds=-2.2;
        for(int id:roster){
            var data=stats.get(id);
            var score=data==null?null:data.selected();
            if(score==null||score.attempts()<4||score.attempts()>100){logOdds+=1.05;continue;}
            if(score.wins()==score.attempts())continue;
            var prior=raw.apply(id);
            var rivals=a.contains(id)?b:a;
            double p=0;
            for(int other:rivals)p+=probability(prior.mean()-raw.apply(other).mean());
            p/=rivals.size();
            double clean=.012+.976*p,noisy=.152+.696*p;
            double ratio=score.wins()*Math.log(noisy/clean)
                    +(score.attempts()-score.wins())*Math.log((1-noisy)/(1-clean));
            logOdds+=Math.clamp(ratio,-1.5,1.5)/(1+Math.pow(prior.uncertainty()/120,2));
        }
        return 1/(1+Math.exp(-logOdds));
    }

    // Approximate the posterior moments on a bounded Gaussian grid. Only
    // pre-game priors, the team result and authenticated role counts are used.
    private static Rating estimate(int id, Rating prior, Rating team, List<Integer> rivals,
            IntFunction<Rating> raw, double rate, double count, double trust,
            double exposure, double corruption, boolean won, Set<Integer> accelerated) {
        double sd=prior.uncertainty();
        boolean provisional=sd>100;
        double variance=sd*sd+4;
        // Update individual evidence separately from the team signal. An established
        // partner in a repeated mismatched roster gets less credit for shared results.
        double shared=(team.mean()-prior.mean())*(1-exposure);
        double center=prior.mean()+shared*(provisional?.18:.2);
        // Integrate over latent performance, then condition skill on performance.
        // Shared match form makes repeated events correlated even for one player.
        double performanceVariance=variance+75*75;
        double width=Math.sqrt(performanceVariance);
        double gain=variance/performanceVariance;
        double[] scales=new double[rivals.size()];
        for(int i=0;i<scales.length;i++){
            double sigma=raw.apply(rivals.get(i)).uncertainty();
            scales[i]=1/Math.sqrt(1+3*Math.pow(Math.log(10)*sigma/400,2)/(Math.PI*Math.PI));
        }
        double effective=count*trust*(1-.2*exposure);
        double sum=0,first=0,second=0,expected=0;
        double noise=.005+.145*corruption;
        for(int j=-16;j<=16;j++){
            double z=j*.25,mean=center+width*z;
            double p=0;
            for(int i=0;i<scales.length;i++)p+=probability((mean-raw.apply(rivals.get(i)).mean())*scales[i]);
            p=noise+(1-2*noise)*p/rivals.size();
            if(j==0)expected=p;
            double logLikelihood=rate*Math.log(p)+(1-rate)*Math.log1p(-p);
            double w=Math.exp(-.5*z*z+effective*logLikelihood);
            sum+=w;first+=w*z;second+=w*z*z;
        }
        double zMean=first/sum;
        double spread=Math.sqrt(variance*(1-gain+gain*Math.max(0,second/sum-zMean*zMean)));
        double residual=rate-expected;
        double evidence=Math.clamp(.82*prior.evidence()+trust*residual*Math.sqrt(count),-5,5);
        double delta=center-prior.mean()+gain*width*zMean;
        boolean speed=won && rate<1 && trust>.75 && residual>.06 && delta>0 &&
                prior.games()>=2 && prior.evidence()>1 && evidence>1.6;
        if(speed){
            accelerated.add(id);
            delta*=1.2;
            // Sustained positive surprises can indicate a stale low prior.
            if(evidence>2.4 && prior.evidence()>2 && trust>.9){
                delta=Math.min(107,delta*2);
                spread=Math.max(spread,85);
            }
            spread=Math.max(spread,.90*sd);
        }
        // Preserve uncertainty when early evidence was clipped, so the next
        // independent observation can still correct an overconfident prior.
        double cap=speed||provisional?107:70;
        if(Math.abs(delta)>cap)spread=Math.max(spread,.94*sd);
        else if(provisional && Math.abs(residual)>.2)spread=Math.max(spread,(.72+.12*corruption)*sd);
        return new Rating(prior.mean()+Math.clamp(delta,-cap,cap),Math.clamp(spread,25,350),evidence,team.games());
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
        if(calibrated)for(int id:roster){
            Rating r=raw.apply(id);
            if(r.uncertainty()<=70)anchors.put(id,r.mean());
        }
        double corruption=calibrated?noisePosterior(roster,stats,a,b,raw):0;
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
                if (calibrated && data==null) {
                    Rating before=raw.apply(id),after=result.get(id);
                    // Avoid switching to full team credit on a missing report.
                    double weight=before.uncertainty()>100?.55:.3;
                    result.put(id,new Rating(before.mean()+weight*(after.mean()-before.mean()),
                            before.uncertainty(),before.evidence(),after.games()));
                    continue;
                }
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
                    if (streak>0) trust*=won?.65:.15;
                    // Extreme short reports are weaker than repeated partial evidence.
                    if(score.attempts()<8)trust*=.75;
                    Rating next=estimate(id,prior,team,opponents,raw,rate,n,trust,
                            exposure.getOrDefault(id,0.),corruption,won,accelerated);
                    // A single provisional correction should not move every other member.
                    excess+=Math.clamp(next.mean()-team.mean(),-35,35);
                    observed.add(id);
                    result.put(id,next);
                    continue;
                }
                // Legacy estimator for uncalibrated environments.
                double noiseRate=.045;
                double expected=noiseRate+(1-2*noiseRate)*expectation;
                slope*=1-2*noiseRate;
                double residual=rate-expected;
                double variance=team.uncertainty()*team.uncertainty()+25;
                double noise=expected*(1-expected)/n+.0064;
                double gain=variance*slope/(noise+variance*slope*slope);
                double weight=trust*n/(n+3);

                double evidence=Math.clamp(.82*prior.evidence()+trust*residual*Math.sqrt(n),-5,5);
                double shift=(1-weight)*(team.mean()-prior.mean())+weight*gain*residual;
                boolean speed=trust>.55 && residual>0 && shift>0 &&
                        new Rating(prior.mean(),team.uncertainty(),evidence,team.games()).accelerating();
                if (speed) { accelerated.add(id); shift*=1.25; }
                double discount=.85*exposure.getOrDefault(id,0.);
                shift*=1-discount;
                double limit=speed?107:77;

                double uncertainty=Math.sqrt(variance*(1-(1-discount)*weight*gain*slope));

                if (Math.abs(shift)>limit) uncertainty=Math.max(uncertainty,prior.uncertainty()*.9);
                double mean=prior.mean()+Math.clamp(shift,-limit,limit);
                excess+=mean-team.mean();
                observed.add(id);
                result.put(id,new Rating(mean,Math.clamp(uncertainty,25,350),evidence,team.games()));
            }
        }
        // Preserve team-only updates and cap the per-player cost of a shared correction.
        if (observed.size()>=2) {
            double correction=Math.clamp((calibrated?.35:.85)*excess/observed.size(),-8,8);
            for (int id:observed) {
                Rating r=result.get(id);
                result.put(id,new Rating(r.mean()-correction*(1-.8*exposure.getOrDefault(id,0.)),r.uncertainty(),r.evidence(),r.games()));
            }
        }

        // Freeze both teams before a simultaneous approximate Bayesian update.
        var local=new HashMap<>(result);
        // An opponent report also observes the opposing roster. Approximate
        // its likelihood gradient with uniform encounter probabilities.
        if(calibrated) for(var side:List.of(a,b)){
            var reporters=side==a?b:a;
            double gradient=0, information=0;
            for(int id:reporters){
                var statsRow=stats.get(id);
                var score=statsRow==null?null:statsRow.selected();
                if(score==null||score.attempts()<4||score.attempts()>100
                        ||score.wins()==score.attempts()||history(id).risk()>.5)continue;
                Rating r=raw.apply(id);
                double p=0;
                for(int other:side)p+=probability(r.mean()-(observed.contains(other)?local.get(other):raw.apply(other)).mean());
                double noise=.005+.145*corruption;
                p=noise+(1-2*noise)*p/side.size();
                double slope=(1-2*noise)*Math.log(10)/(400*side.size());
                double n=Math.min(16,score.attempts())/(1.5+Math.pow(r.uncertainty()/110,2));
                gradient+=n*slope*(p-(double)score.wins()/score.attempts());
                information+=n*slope*slope*p*(1-p);
            }
            for(int id:side){
                Rating prior=raw.apply(id),next=result.get(id);
                double variance=next.uncertainty()*next.uncertainty();
                double shift=variance*gradient/(1+variance*information);
                
                // Shared evidence is less informative about a repeat partner.
                // Keep direct role observations separate from this credit.
                double independent=1-.9*exposure.getOrDefault(id,0.);
                double revision=smooth(id,prior,reporters,raw);
                double delta=next.mean()-prior.mean()+independent*Math.clamp(shift,-25,25)
                        +revision+pooledPrior(id,prior)-prior.mean();
                result.put(id,new Rating(prior.mean()+Math.clamp(delta,-115,115),
                        next.uncertainty(),next.evidence(),next.games()));
            }
        }
        return result;
    }
}

