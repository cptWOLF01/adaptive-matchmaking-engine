package mm;

import java.util.*;
import static mm.Engine.*;

/** Seeded season replay. Hidden skills and cohort labels are available only to the simulator. */
public final class Season {
    enum Mode {
        FIFO(Policy.FIFO), ELO(Policy.ELO), ADAPTIVE(Policy.ADAPTIVE),
        PARTY(Policy.ADAPTIVE), RETURN(Policy.ADAPTIVE), EXPERIMENT(Policy.ADAPTIVE), COMPETITIVE(Policy.ADAPTIVE), PERFORMANCE(Policy.ADAPTIVE),
        CLEAN(Policy.ADAPTIVE), NOISY(Policy.ADAPTIVE), MISSING(Policy.ADAPTIVE),
        INFLATED(Policy.ADAPTIVE), MIXED(Policy.ADAPTIVE);
        boolean phase9() {
            return switch (this) {
                case CLEAN, NOISY, MISSING, INFLATED, MIXED -> true;
                default -> false;
            };
        }
        boolean optimized() { return this==COMPETITIVE || this==PERFORMANCE || phase9(); }
        final Policy policy;
        Mode(Policy policy) { this.policy = policy; }
        boolean learnParties() {return optimized() || this==PARTY || this==EXPERIMENT;}
        boolean refreshReturns() {return this==RETURN || this==EXPERIMENT;}
    }

    static final int SIZE = 5, MAX_PING = 100, TICKS = 16;
    private static final int[][] PING = {{24,68,133},{65,27,83},{139,86,32}};
    private static final int[] GROUPS = {2,2,3,1,1,1,1,1,1,1,1,1,1,1,1,1};
    private final int population;
    private final long seed;
    private final Mode mode;
    private final Competitive competitive=new Competitive();
    private final Random schedule, telemetry;
    private final SimulatedScores.Feed feed;
    private final Rating[] ratings;
    private final double[] skill, initial, initialSkill, synergy;
    private final int[] home, lastPlayed;
    private final boolean[] accelerated;
    private final Map<List<Integer>,Double> learned = new HashMap<>();
    private final List<Integer> waits = new ArrayList<>(), pings = new ArrayList<>();
    private final List<String> checkpoints = new ArrayList<>();
    private int games, entries, blocked, expired, close, predicted, rerouted, returns, repeats;
    private double gaps, brier, oddsError, returnError, boostGain, lastMovement;
    private int boostGames, boostWins, lastUpdates;

    Season(long seed, int population, Mode mode) {
        this(seed,population,mode,false);
    }

    Season(long seed,int population,Mode mode,boolean phase10) {
        this(seed,population,mode,phase10?10:9);
    }

    Season(long seed,int population,Mode mode,int version) {
        if (population < 100 || population % 100 != 0) throw new IllegalArgumentException("Use multiples of 100");
        this.seed = seed;
        this.population = population;
        this.mode = mode;
        feed=mode.phase9()?new SimulatedScores.Feed(SimulatedScores.Scenario.valueOf(mode.name()),seed,version):null;
        schedule = new Random(seed);
        telemetry=new Random(~seed);
        ratings = new Rating[population];
        skill = new double[population];
        initial = new double[population];
        synergy = new double[population];
        home = new int[population];
        lastPlayed = new int[population];
        accelerated = new boolean[population];
        for (int id=0; id<population; id++) {
            double tier = schedule.nextDouble();
            skill[id] = (tier < .25 ? 1200 : tier < .9 ? 1500 : 1900) + 120*schedule.nextGaussian();
            home[id] = schedule.nextInt(3);
            synergy[id] = 10 + schedule.nextDouble()*70;
            boolean rookie = schedule.nextDouble() < .2;
            initial[id] = rookie ? 1500 : skill[id] + 50*schedule.nextGaussian();
            // One recurring carry duo per hundred players, then solo play after day 60.
            if (id%100==0) { skill[id]=2150; initial[id]=1350; rookie=true; }
            if (id%100==1) { skill[id]=initial[id]=1250; rookie=false; home[id]=home[id-1]; }
            ratings[id] = new Rating(initial[id],rookie ? 260 : 60);
        }
        initialSkill = skill.clone();
    }

    record Entry(List<Integer> ids, int joined, int[][] latency) {}

    // Minimize the worst connection in the party. Reject the entire ticket if necessary.
    static int region(int[][] latency) {
        int best=-1, cost=MAX_PING+1;
        for (int r=0; r<PING.length; r++) {
            int worst=0;
            for (int[] links : latency) worst=Math.max(worst,links[r]);
            if (worst<cost) { best=r; cost=worst; }
        }
        return best;
    }

    private List<Entry> arrivals(int day) {
        var arrivals = new ArrayList<Entry>();
        double activity = day%7 < 2 ? .95 : .65;
        for (int id=0, group=0;id<population;group++) {
            int first=id, count=GROUPS[group%GROUPS.length];
            boolean carry=first%100==0 && day<=60;
            boolean inactive=first%20==7 && day>=31 && day<=50;
            boolean attend=!inactive && (carry || schedule.nextDouble()<activity);
            boolean together=carry || (first%100!=0 && schedule.nextDouble()<.75);
            List<Integer> ids=new ArrayList<>();
            for (;id<first+count;id++) {
                skill[id]+=schedule.nextGaussian()*3;
                if (first%20==7 && day==51) skill[id]-=100;
                if (attend) ids.add(id);
            }
            if (!attend) continue;
            if (together) arrivals.add(entry(ids));
            else for (int member:ids) arrivals.add(entry(List.of(member)));
        }
        Collections.shuffle(arrivals,schedule);
        return arrivals;
    }

    private Entry entry(List<Integer> ids) {
        int[][] latency=new int[ids.size()][3];
        for (int i=0;i<ids.size();i++) {
            int spike=schedule.nextDouble()<.025 ? 90 : 0;
            for (int r=0;r<3;r++)
                latency[i][r]=PING[home[ids.get(i)]][r]+schedule.nextInt(18)+spike;
        }
        return new Entry(List.copyOf(ids),schedule.nextInt(6),latency);
    }

    static Rating returning(Rating previous, int days) {
        if (days<14) return previous;
        return new Rating(previous.mean(),Math.min(300,Math.hypot(previous.uncertainty(),25*Math.sqrt(days))),
                previous.evidence()*Math.exp(-days/14.0),previous.games());
    }

    static double learn(double old, double residual, int size) {
        if (size==1) return 0;
        return Math.clamp(.97*old+20*residual,-60,90);
    }

    private void day(int day) {
        var queues=List.of(new ArrayList<Party>(),new ArrayList<Party>(),new ArrayList<Party>());
        var original=new IdentityHashMap<Party,Entry>();
        for (Entry e:arrivals(day)) {
            entries+=e.ids.size();
            int r=region(e.latency);
            if (r<0) { blocked+=e.ids.size(); continue; }
            double adjustment=mode.learnParties() ? learned.getOrDefault(e.ids,0.0) : 0;
            var members=new ArrayList<Player>();
            for (int i=0;i<e.ids.size();i++) {
                int id=e.ids.get(i);
                if (r!=home[id]) rerouted++;
                Rating raw=effective(id,day);
                // Project the party estimate only into this snapshot. Never store it as individual skill.
                Rating projected=new Rating(raw.mean()+adjustment,raw.uncertainty(),raw.evidence(),raw.games());
                members.add(new Player(id,projected,e.latency[i][r]));
            }
            Party party=new Party(e.joined,members);
            if (mode.optimized()) party=competitive.project(party);
            queues.get(r).add(party);
            original.put(party,e);
        }
        var assigned=new HashSet<Integer>();
        for (int r=0;r<queues.size();r++) {
            var queue=queues.get(r);
            Random outcomes=new Random(seed*1000003L+day*17L+r);
            for (int tick=0;tick<TICKS && !queue.isEmpty();tick++) {
                var used=new HashSet<Party>();
                for (Match game:mode.optimized() ? competitive(queue,tick,SIZE,MAX_PING) : match(queue,tick,SIZE,MAX_PING,mode.policy)) {
                    double gap=truth(game.a())-truth(game.b());
                    double actual=probability(gap);
                    double outcome=outcomes.nextDouble()<actual ? 1 : 0;
                    double error=outcome-game.probability();
                    var updates=feed!=null
                            ? feed.finish(competitive,game,outcome==1,id->effective(id,day),skill,telemetry,new HashSet<>())
                            : mode==Mode.PERFORMANCE
                            ? Performance.finish(competitive,game,outcome==1,id->effective(id,day),
                                    SimulatedScores.sample(game,skill,telemetry))
                            : mode==Mode.COMPETITIVE
                            ? competitive.finish(game,outcome==1,id->effective(id,day)) : null;
                    if (updates!=null) repeats=competitive.repeats();
                    games++;
                    gaps+=Math.abs(gap);
                    oddsError+=Math.abs(actual-game.probability());
                    brier+=error*error;
                    if (Math.abs(actual-.5)<=.05) close++;
                    if (Math.abs(game.probability()-.5)<=.05) predicted++;
                    for (var team:List.of(game.a(),game.b())) {
                        boolean sideA=team==game.a();
                        double residual=sideA ? error : -error;
                        int size=0;
                        for (Party p:team) {
                            Entry e=original.get(p);
                            if (e==null || !used.add(p) || p.members().size()!=e.ids.size())
                                throw new IllegalStateException("Split or reused party");
                            size+=p.members().size();
                            if (updates==null && e.ids.size()>1 && mode.learnParties()) {
                                if (learned.containsKey(e.ids)) repeats++;
                                learned.put(e.ids,learn(learned.getOrDefault(e.ids,0.0),residual,e.ids.size()));
                            }
                            for (Player player:p.members()) {
                                int id=player.id();
                                if (!assigned.add(id) || player.ping()>MAX_PING || tick<p.joined())
                                    throw new IllegalStateException("Invalid assignment");
                                waits.add(tick-p.joined());
                                pings.add(player.ping());
                                Rating prior=effective(id,day);
                                Rating updated=updates!=null ? updates.get(id) : prior.update(mode.policy,residual,SIZE);
                                if (lastPlayed[id]>0 && day-lastPlayed[id]>=14) {
                                    returns++;
                                    returnError+=Math.abs(updated.mean()-skill[id]);
                                }
                                if (id%100==1 && e.ids.size()==2) {
                                    boostGames++;
                                    if (sideA==(outcome==1)) boostWins++;
                                    boostGain+=updated.mean()-prior.mean();
                                }
                                if (day>80) {lastUpdates++;lastMovement+=Math.abs(updated.mean()-prior.mean());}
                                accelerated[id]|=updated.accelerating();
                                ratings[id]=updated;
                                lastPlayed[id]=day;
                            }
                        }
                        if (size!=SIZE) throw new IllegalStateException("Invalid team size");
                    }
                }
                queue.removeIf(used::contains);
            }
            for (Party p:queue) expired+=p.members().size();
        }
        if (entries!=games*10+blocked+expired) throw new IllegalStateException("Missing player");
    }

    private Rating effective(int id,int day) {
        if (mode.optimized() && lastPlayed[id]>0)
            return Competitive.returning(ratings[id],day-lastPlayed[id]);
        return mode.refreshReturns() && lastPlayed[id]>0
                ? returning(ratings[id],day-lastPlayed[id]) : ratings[id];
    }

    private double truth(List<Party> team) {
        double total=0;
        for (Party p:team) {
            double bonus=synergy[p.members().getFirst().id()]*(p.members().size()-1);
            for (Player player:p.members())
                total+=skill[player.id()]+bonus-.6*Math.max(0,player.ping()-40);
        }
        return total/SIZE;
    }

    static final String HEADER="seed,population,mode,day,entries,games,blocked,expired,trueClosePct,predictedClosePct,gap,oddsErrorPP,brier,waitP50,waitP95,waitP99,pingP95,rerouted,mae,drift,returns,returnMAE,carryGames,recipientWinPct,recipientNetGain,recipientBias,carrierMAE,acceleratingEver,learnedRepeats,lateMovement";
    private static double ratio(double sum,int count) {return count==0 ? 0 : sum/count;}
    private static int percentile(List<Integer> sorted,double q) {
        return sorted.isEmpty()?0:sorted.get((int)Math.ceil(sorted.size()*q)-1);
    }

    private String snapshot(int day) {
        double error=0,drift=0,recipient=0,carrier=0;
        int flags=0;
        for(int i=0;i<population;i++) {
            error+=Math.abs(ratings[i].mean()-skill[i]);
            drift+=ratings[i].mean()-initial[i]-(skill[i]-initialSkill[i]);
            if (i%100==1) recipient+=ratings[i].mean()-skill[i];
            if (i%100==0) carrier+=Math.abs(ratings[i].mean()-skill[i]);
            if (accelerated[i]) flags++;
        }
        Collections.sort(waits);
        Collections.sort(pings);
        return String.format(Locale.ROOT,
                "%d,%d,%s,%d,%d,%d,%d,%d,%.3f,%.3f,%.3f,%.3f,%.5f,%d,%d,%d,%d,%d,%.3f,%.3f,%d,%.3f,%d,%.3f,%.3f,%.3f,%.3f,%d,%d,%.3f",
                seed,population,feed==null?mode:feed.label(),day,entries,games,blocked,expired,ratio(100.0*close,games),
                ratio(100.0*predicted,games),ratio(gaps,games),ratio(100*oddsError,games),ratio(brier,games),
                percentile(waits,.5),percentile(waits,.95),percentile(waits,.99),percentile(pings,.95),rerouted,
                error/population,drift/population,returns,ratio(returnError,returns),boostGames,
                ratio(100.0*boostWins,boostGames),boostGain*100/population,recipient*100/population,
                carrier*100/population,flags,repeats,ratio(lastMovement,lastUpdates));
    }

    List<String> run(int days) {
        for(int day=1;day<=days;day++) {
            day(day);
            if(day==20 || day==60 || day==days) checkpoints.add(snapshot(day));
        }
        return List.copyOf(checkpoints);
    }

    public static void main(String[] args) {
        long first=args.length>0?Long.parseLong(args[0]):30000;
        int count=args.length>1?Integer.parseInt(args[1]):20;
        if (count<1) throw new IllegalArgumentException("Positive seed count required");
        System.out.println(HEADER);
        boolean phase12=args.length>2 && args[2].equals("--phase12");
        boolean phase10=phase12 || args.length>2 && args[2].equals("--phase10");
        for(int n:new int[]{100,500})
            for(int i=0;i<count;i++) {
                for(Mode mode:Mode.values())
                    if (phase10 || !mode.optimized() || args.length>2 && (args[2].equals("--phase9") ||
                            !mode.phase9() && args[2].equals("--phase8") ||
                            mode==Mode.COMPETITIVE && args[2].equals("--compare")))
                        new Season(first+i,n,mode).run(100).forEach(System.out::println);
                if (phase10) for (Mode mode:Mode.values()) if (mode.phase9())
                    new Season(first+i,n,mode,true).run(100).forEach(System.out::println);
                if (phase12) for (Mode mode:Mode.values()) if (mode.phase9())
                    new Season(first+i,n,mode,12).run(100).forEach(System.out::println);
            }
    }
}
