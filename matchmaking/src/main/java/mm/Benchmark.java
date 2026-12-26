package mm;

import java.util.*;
import static mm.Engine.*;

public final class Benchmark {
    private static final int SIZE = 5, ROUNDS = 20;

    private static double truth(List<Party> team, double[] skills) {
        double sum = 0;
        for (Party party : team)
            for (Player player : party.members())
                sum += skills[player.id()] + 20 * (party.members().size() - 1);
        return sum / SIZE;
    }

    static long percentile(List<Long> sorted, double fraction) {
        return sorted.get((int)Math.ceil(sorted.size() * fraction) - 1);
    }

    static String run(long seed, int population, Policy policy, boolean timing) {
        return simulate(seed,population,policy,timing,false);
    }

    static String simulate(long seed, int population, Policy policy, boolean timing, boolean audit) {
        return simulate(seed,population,policy,timing,audit,null,null);
    }

    private static String simulate(long seed,int population,Policy policy,boolean timing,boolean audit,Competitive candidate,Random telemetry) {
        return simulate(seed,population,policy,timing,audit,candidate,telemetry,null,null);
    }

    private static String simulate(long seed,int population,Policy policy,boolean timing,boolean audit,
                                   Competitive candidate,Random telemetry,SimulatedScores.Feed feed,
                                   java.io.PrintWriter cohorts) {
        Random random = new Random(seed);
        double[] skill = new double[population];
        Rating[] ratings = new Rating[population];
        boolean[] accurate = new boolean[population], flagged = new boolean[population], boosted = new boolean[population];
        double mae10 = 0;
        for (int i = 0; i < population; i++) {
            skill[i] = 1500 + random.nextGaussian() * 240;
            boolean newPlayer = i % 4 == 0;
            double estimate = newPlayer ? 1500 : skill[i] + random.nextGaussian() * 60;
            if (i % 20 == 0) estimate = skill[i] - 500;
            ratings[i] = new Rating(estimate, newPlayer ? 260 : 60);
            accurate[i] = Math.abs(estimate-skill[i]) <= 50;
        }

        var waits = new ArrayList<Long>();
        var noviceWaits = new ArrayList<Long>();
        int noviceClose = 0;
        double probabilityError = 0;
        var nanos = new ArrayList<Long>();
        int games = 0, close = 0, trueClose = 0, duplicates = 0;
        double gaps = 0, brier = 0;
        for (int round = 0; round < ROUNDS; round++) {
            var queue = new ArrayList<Party>();
            var assigned = new HashSet<Integer>();
            Random outcomes = new Random(seed + 31L * round);
            for (int id = 0; id < population;) {
                int count = Math.min(population - id, random.nextDouble() < .2 ? 2 : 1);
                var members = new ArrayList<Player>();
                for (int j = 0; j < count; j++, id++)
                    members.add(new Player(id, ratings[id], random.nextInt(15, 106)));
                Party party=new Party(random.nextInt(5),members);
                queue.add(candidate==null ? party : candidate.project(party));
            }

            for (int tick = 0; tick < 15; tick++) {
                long start = System.nanoTime();
                var matches = candidate!=null ? competitive(queue,tick,SIZE,100) : match(queue, tick, SIZE, 100, policy);
                nanos.add(System.nanoTime() - start);
                var used = new HashSet<Party>();
                for (Match game : matches) {
                    games++;
                    double gap = truth(game.a(), skill) - truth(game.b(), skill);
                    gaps += Math.abs(gap);
                    double actual = probability(gap);
                    probabilityError += Math.abs(actual-game.probability());
                    if (Math.abs(actual - .5) <= .05) trueClose++;
                    if (Math.abs(game.probability() - .5) <= .05) close++;
                    double error = (outcomes.nextDouble() < actual ? 1 : 0) - game.probability();
                    var accelerated=new HashSet<Integer>();
                    var updates=feed!=null ? feed.finish(candidate,game,error>0,id->ratings[id],skill,telemetry,accelerated)
                            : telemetry!=null ? Performance.finish(candidate,game,error>0,id->ratings[id],
                                    SimulatedScores.sample(game,skill,telemetry),accelerated)
                            : candidate==null ? null : candidate.finish(game,error>0,id->ratings[id]);
                    brier += error * error;
                    for (var team : List.of(game.a(), game.b())) {
                        used.addAll(team);
                        for (Party party : team) {
                            for (Player player : party.members()) {
                                int id = player.id();
                                if (!assigned.add(id)) duplicates++;
                                waits.add((long)tick - party.joined());
                                if (id % 4 == 0) {
                                    noviceWaits.add((long)tick - party.joined());
                                    if (Math.abs(actual-.5) <= .05) noviceClose++;
                                }
                                double residual = team == game.a() ? error : -error;
                                ratings[id] = updates!=null ? updates.get(id) : ratings[id].update(policy, residual, SIZE);
                                boosted[id] |= telemetry!=null ? accelerated.contains(id) : ratings[id].accelerating() && residual > 0;
                                // Performance may cross the threshold before the posterior tightens.
                                flagged[id] |= boosted[id] || ratings[id].accelerating();
                            }
                        }
                    }
                }
                queue.removeIf(used::contains);
            }
            if (round == 9)
                for (int i=0;i<population;i+=20) mae10 += Math.abs(skill[i]-ratings[i].mean());
        }

        Collections.sort(waits);
        Collections.sort(nanos);
        double underestimatedError = 0;
        for (int i = 0; i < population; i += 20)
            underestimatedError += Math.abs(skill[i] - ratings[i].mean());
        if (audit) {
            if (cohorts!=null && feed!=null) feed.audit(cohorts,skill,ratings);
            Collections.sort(noviceWaits);
            int detected=0, accelerated=0, controls=0, controlFlags=0, controlBoosts=0;
            double controlError=0;
            int provisionalControls=0, provisionalBoosts=0;
            for (int i=0;i<population;i++) {
                if (i%20==0) {
                    if (flagged[i]) detected++;
                    if (boosted[i]) accelerated++;
                }
                if (accurate[i]) {
                    controls++;
                    if (flagged[i]) controlFlags++;
                    if (boosted[i]) controlBoosts++;
                    if (i%4==0) {
                        provisionalControls++;
                        if (boosted[i]) provisionalBoosts++;
                    }
                    controlError+=Math.abs(skill[i]-ratings[i].mean());
                }
            }
            return String.format(Locale.ROOT,
                    "%d,%d,%s,%d,%.3f,%.3f,%.3f,%.5f,%.3f,%d,%d,%.3f,%d,%d,%d,%.3f,%d,%d,%d,%d,%d,%d,%.3f,%d,%d",
                    seed,population,feed!=null?feed.label():telemetry!=null?"PERFORMANCE":candidate==null?policy:"COMPETITIVE",games,100.0*trueClose/games,gaps/games,
                    100*probabilityError/games,brier/games,underestimatedError/Math.ceil(population/20.0),
                    percentile(waits,.95),population*ROUNDS-waits.size(),100.0*noviceClose/noviceWaits.size(),
                    percentile(noviceWaits,.95),population/4*ROUNDS-noviceWaits.size(),duplicates,
                    mae10/Math.ceil(population/20.0),population/20,detected,accelerated,controls,
                    controlFlags,controlBoosts,controlError/controls,provisionalControls,provisionalBoosts);
        }
        String report = String.format(Locale.ROOT,
                "%d %s games=%d unmatched=%d predicted=%.1f%% true=%.1f%% gap=%.1f Brier=%.4f wait=%d/%d/%ds MAE20=%.1f duplicates=%d",
                population, policy, games, population * ROUNDS - waits.size(),
                100.0 * close / games, 100.0 * trueClose / games, gaps / games, brier / games,
                percentile(waits,.5), percentile(waits,.95), percentile(waits,.99),
                underestimatedError / Math.ceil(population / 20.0), duplicates);
        if (!timing) return report;
        return report + String.format(Locale.ROOT, " tickP95=%.3fms games/s=%.0f",
                percentile(nanos,.95) / 1e6, games * 1e9 / nanos.stream().mapToLong(Long::longValue).sum());
    }

    public static void main(String[] args) throws java.io.IOException {
        boolean phase12=args.length>0 && args[0].equals("--phase12");
        boolean phase10=phase12 || args.length>0 && args[0].equals("--phase10");
        boolean phase9=phase10 || args.length>0 && args[0].equals("--phase9");
        boolean phase8=phase9 || args.length>0 && args[0].equals("--phase8");
        boolean compare=phase8 || args.length>0 && args[0].equals("--compare");
        if (compare || args.length > 0 && args[0].equals("--audit")) {
            long first = Long.parseLong(args[1]);
            int count = Integer.parseInt(args[2]);
            System.out.println("seed,population,policy,games,trueClosePct,gap,probabilityErrorPP,brier,mae20,p95s,unmatched,newClosePct,newP95s,newUnmatched,duplicates,mae10,underestimated,detected,accelerated,controls,controlFlags,controlBoosts,controlMAE20,provisionalControls,provisionalBoosts");
            try (var cohorts=phase10 && args.length>3 ? new java.io.PrintWriter(args[3],
                    java.nio.charset.StandardCharsets.UTF_8) : null) {
                if (cohorts!=null) cohorts.println("seed,population,policy,cohort,count,absoluteError,signedError");
                for (int n : new int[]{60,500})
                    for (int i=0;i<count;i++) {
                        long seed=first+i;
                        for (Policy p : List.of(Policy.UNASSISTED, Policy.ADAPTIVE))
                            System.out.println(simulate(seed,n,p,false,true));
                        if (compare) System.out.println(simulate(seed,n,Policy.ADAPTIVE,false,true,new Competitive(),null));
                        if (phase8) System.out.println(simulate(seed,n,Policy.ADAPTIVE,false,true,new Competitive(),new Random(~seed)));
                        if (phase9) for (int version:phase12?List.of(9,10,12):phase10?List.of(9,10):List.of(9))
                            for (var scenario:SimulatedScores.Scenario.values())
                                System.out.println(simulate(seed,n,Policy.ADAPTIVE,false,true,new Competitive(),
                                        new Random(~seed),new SimulatedScores.Feed(scenario,seed,version),cohorts));
                    }
                if (cohorts!=null && cohorts.checkError()) throw new java.io.IOException("Cohort output failed");
            }
            return;
        }
        long seed = args.length == 0 ? 42 : Long.parseLong(args[0]);
        System.out.println("seed=" + seed);
        for (int population : new int[]{60, 500})
            for (Policy policy : Policy.values())
                System.out.println(run(seed, population, policy, true));
    }
}
