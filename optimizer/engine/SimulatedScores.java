package mm;

import java.util.*;
import static mm.Engine.*;

/** Simulation only. A separate random stream leaves outcomes and arrivals untouched. */
final class SimulatedScores {
    enum Scenario { CLEAN, NOISY, MISSING, INFLATED, MIXED }

    /** Corrupt only the post-game feed. Keep the contest random stream paired. */
    static final class Feed {
        final Scenario scenario;
        private final Random faults;
        private final Map<Integer,Integer> streaks=new HashMap<>();
        private final long seed;
        private final Robust robust;
        private final int version;

        Feed(Scenario scenario,long seed) {
            this(scenario,seed,false);
        }

        Feed(Scenario scenario,long seed,boolean phase10) {
            this(scenario,seed,phase10?10:9);
        }

        Feed(Scenario scenario,long seed,int version) {
            this.scenario=scenario;
            this.seed=seed;
            this.version=version;
            robust=version>=10?new Robust(version>=12):null;
            faults=new Random(seed^0x7647bacdL);
        }

        String label() { return (robust==null?"":"P"+version+"_")+scenario; }

        private Random identity(int id) { return new Random(seed+id*0x9e3779b97f4a7c15L); }

        // Evaluate cohorts after simulation only. Neither estimator sees identities or truth.
        void audit(java.io.PrintWriter out,double[] skills,Rating[] ratings) {
            var roles=Telemetry.Role.values();
            int[] count=new int[roles.length+1];
            double[] absolute=new double[count.length],bias=new double[count.length];
            for(int id=0;id<skills.length;id++) {
                Random rng=identity(id);
                int role=rng.nextInt(roles.length);
                double error=ratings[id].mean()-skills[id];
                count[role]++;
                absolute[role]+=Math.abs(error);
                bias[role]+=error;
                if (rng.nextDouble()<.05 && (scenario==Scenario.MIXED || scenario==Scenario.INFLATED)) {
                    count[roles.length]++;
                    absolute[roles.length]+=Math.abs(error);
                    bias[roles.length]+=error;
                }
            }
            for(int i=0;i<count.length;i++) if(count[i]>0)
                out.printf(Locale.ROOT,"%d,%d,%s,%s,%d,%.5f,%.5f%n",seed,skills.length,label(),
                        i==roles.length?"INFLATED_REPORTERS":roles[i],count[i],absolute[i],bias[i]);
        }

        Map<Integer,Rating> finish(Competitive model,Match game,boolean aWon,
                java.util.function.IntFunction<Rating> priors,double[] skill,Random telemetry,Set<Integer> accelerated) {
            var stats=read(game,skill,telemetry);
            if (robust!=null) return robust.finish(model,game,aWon,priors,stats,accelerated);
            return Performance.finish(model,game,aWon,priors,Telemetry.normalize(stats,streaks),accelerated);
        }

        private Map<Integer,Telemetry.Stats> read(Match game,double[] skill,Random telemetry) {
            var scores=sample(game,skill,telemetry);
            var stats=new HashMap<Integer,Telemetry.Stats>();
            var roles=Telemetry.Role.values();
            for (var entry:scores.entrySet()) {
                int id=entry.getKey();
                // Keep role and persistent inflated reporters stable across games.
                Random identity=identity(id);
                var role=roles[identity.nextInt(roles.length)];
                boolean inflated=identity.nextDouble()<.05;
                double missing=faults.nextDouble();
                int wins=entry.getValue().wins(), noisy=0;
                for (int i=0;i<12;i++) if ((i<wins) != (faults.nextDouble()<.15)) noisy++;
                boolean mixed=scenario==Scenario.MIXED;
                if ((mixed || scenario==Scenario.MISSING) && missing<.30) continue;
                if (mixed || scenario==Scenario.NOISY) wins=noisy;
                if ((mixed || scenario==Scenario.INFLATED) && inflated) wins=12;
                var score=new Performance.Score(wins,12);
                stats.put(id,switch (role) {
                    case DUELIST -> new Telemetry.Stats(role,score,null,null);
                    case SUPPORT -> new Telemetry.Stats(role,null,score,null);
                    case OBJECTIVE -> new Telemetry.Stats(role,null,null,score);
                });
            }
            return stats;
        }
    }
    static Map<Integer,Performance.Score> sample(Match game,double[] skill,Random random) {
        var a=Performance.players(game.a());
        var b=Performance.players(game.b());
        var scores=new HashMap<Integer,Performance.Score>();
        for (var side:List.of(a,b)) {
            var opponents=side==a?b:a;
            for (int id:side) {
                int wins=0;
                double form=skill[id]+random.nextGaussian()*75;
                for (int i=0;i<12;i++) {
                    int other=opponents.get(random.nextInt(opponents.size()));
                    if (random.nextDouble()<probability(form-skill[other])) wins++;
                }
                scores.put(id,new Performance.Score(wins,12));
            }
        }
        return scores;
    }
}
