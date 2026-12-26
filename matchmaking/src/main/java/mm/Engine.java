package mm;

import java.util.*;

public final class Engine {
    public enum Policy { FIFO, ELO, PREVIOUS, UNASSISTED, ADAPTIVE }

    public record Rating(double mean, double uncertainty, double evidence, int games) {
        public Rating(double mean, double uncertainty) {
            this(mean, uncertainty, 0, 0);
        }

        public Rating {
            if (games < 0 || !Double.isFinite(evidence) || Math.abs(evidence) > 5)
                throw new IllegalArgumentException("Invalid calibration history");
            if (!Double.isFinite(mean) || !(uncertainty >= 0 && uncertainty <= 350))
                throw new IllegalArgumentException("Invalid rating");
        }

        public boolean accelerating() {
            // Stronger evidence is needed for established or already above-prior ratings.
            double threshold = uncertainty < 150 ? 3.5 : mean < 1500 ? 1.45 : 3.1;
            return games >= 5 && evidence >= threshold;
        }

        public Rating update(Policy policy, double residual) {
            return update(policy, residual, 1);
        }

        public Rating update(Policy policy, double residual, int teamSize) {
            if (teamSize < 1) throw new IllegalArgumentException("Invalid team size");
            if (!Double.isFinite(residual) || Math.abs(residual) > 1)
                throw new IllegalArgumentException("Expected outcome minus probability");
            if (policy == Policy.ELO || policy == Policy.FIFO) return new Rating(mean + 24 * residual, uncertainty);
            // Local logistic approximation. Each player contributes 1/teamSize to team mean.
            double slope = Math.log(10) / (400.0 * teamSize);
            double variance = uncertainty * uncertainty;
            double posterior = variance / (1 + .25 * variance * slope * slope);
            double multiplier = policy == Policy.PREVIOUS ? 1.5 : 1.5 + .6 * Math.clamp((uncertainty - 150) / 60, 0, 1);
            double gain = Math.max(4, posterior * slope * multiplier);
            double shift = Math.clamp(gain * residual, -65, 65);
            double nextUncertainty = Math.max(30, Math.sqrt(posterior));
            if (policy != Policy.ADAPTIVE) return new Rating(mean + shift, nextUncertainty);
            double nextEvidence = Math.clamp(.94 * evidence + residual, -5, 5);
            Rating next = new Rating(mean + shift, nextUncertainty, nextEvidence, games + 1);
            if (!next.accelerating() || residual <= 0) return next;
            // Use the existing population prior only when it agrees with repeated wins.
            double allowance = nextEvidence >= 3.1 ? 12 : 0;
            double correction = Math.clamp((1500 - next.mean) * .4, 0, 50 - allowance);
            double bonus = Math.min(1, 2 * residual) * (allowance + correction);
            return new Rating(next.mean + bonus, nextUncertainty, nextEvidence, games + 1);
        }
    }

    public record Player(int id, Rating rating, int ping) {
        public Player {
            Objects.requireNonNull(rating);
            if (ping < 0) throw new IllegalArgumentException("Negative ping");
        }
    }

    public record Party(int joined, List<Player> members) {
        public Party {
            members = List.copyOf(members);
            if (members.isEmpty() || joined < 0) throw new IllegalArgumentException();
        }

        double strength() {
            if (members.size() == 1) return members.getFirst().rating.mean;
            return members.stream().mapToDouble(p -> p.rating.mean).average().orElseThrow()
                    + 20 * (members.size() - 1);
        }

        double uncertainty() {
            double sum = 0;
            for (Player p : members) sum += p.rating.uncertainty;
            return sum;
        }

        // Matchmaking-only shrinkage toward the initial rating. Never overwrite stored ratings.
        double estimate(boolean adaptive) {
            if (!adaptive) return strength();
            double sum = 0;
            for (Player p : members) {
                double u = Math.max(0, p.rating.uncertainty - 100);
                double trust = 1 / (1 + u * u / (180 * 180));
                sum += 1500 + (p.rating.mean - 1500) * trust;
            }
            return sum / members.size() + 20 * (members.size() - 1);
        }
    }

    public record Match(List<Party> a, List<Party> b, double probability) {
        public Match {
            a = List.copyOf(a);
            b = List.copyOf(b);
        }
    }

    public static double probability(double gap) {
        return 1 / (1 + Math.pow(10, -gap / 400));
    }

    private static final class Team {
        final List<Party> parties = new ArrayList<>();
        int size;
        double total;
        double uncertainty;
        double variance;

        void add(Party party, boolean adaptive) {
            parties.add(party);
            size += party.members.size();
            total += party.estimate(adaptive) * party.members.size();
            uncertainty += party.uncertainty();
            for (Player p : party.members) variance += p.rating.uncertainty * p.rating.uncertainty;
        }
    }

    // One best equal-size swap keeps parties intact and bounds work to O(team size squared).
    private static void balance(Team a, Team b, boolean adaptive) {
        double gap = a.total - b.total;
        // Prefer similar exposure to uncertain ratings on each side.
        double weight = adaptive ? .15 : 0;
        double uncertaintyGap = a.uncertainty - b.uncertainty;
        double best = Math.hypot(gap, weight * uncertaintyGap);
        if (best == 0) return;
        double transfer = 0;
        int left = -1, right = -1;
        for (int i = 0; i < a.parties.size(); i++) {
            Party x = a.parties.get(i);
            for (int j = 0; j < b.parties.size(); j++) {
                Party y = b.parties.get(j);
                if (x.members.size() != y.members.size()) continue;
                double delta = (x.estimate(adaptive) - y.estimate(adaptive)) * x.members.size();
                double risk = uncertaintyGap - 2 * (x.uncertainty() - y.uncertainty());
                double remaining = Math.hypot(gap - 2 * delta, weight * risk);
                if (remaining < best) {
                    best = remaining;
                    transfer = delta;
                    left = i;
                    right = j;
                }
            }
        }
        if (left >= 0) {
            Party x = a.parties.set(left, b.parties.get(right));
            b.parties.set(right, x);
            a.total -= transfer;
            b.total += transfer;
        }
    }

    // One snapshot per tick. The caller removes matched parties before the next tick.
    public static List<Match> match(List<Party> queue, int now, int size, int maxPing, Policy policy) {
        return match(queue, now, size, maxPing, policy, Integer.MAX_VALUE);
    }

    public static List<Match> match(List<Party> queue, int now, int size, int maxPing, Policy policy, int limit) {
        return match(queue,now,size,maxPing,policy,limit,false);
    }

    public static List<Match> competitive(List<Party> queue, int now, int size, int maxPing) {
        return match(queue,now,size,maxPing,Policy.ADAPTIVE,Integer.MAX_VALUE,true);
    }

    public static List<Match> competitive(List<Party> queue, int now, int size, int maxPing,int limit) {
        return match(queue,now,size,maxPing,Policy.ADAPTIVE,limit,true);
    }

    // Precompute valid 5v5 solo splits once, preserving ascending mask tie order.
    private static final int[] SOLO_SPLITS=java.util.stream.IntStream.range(1,1024)
            .filter(m->(m&1)==1 && Integer.bitCount(m)==5).toArray();

    // Hold the anchor fixed to discard mirrored splits. At most 512 masks in 5v5.
    private static void optimize(Team a, Team b) {
        var all=new ArrayList<>(a.parties);
        all.addAll(b.parties);
        int n=all.size();
        if (n>10) { balance(a,b,true); return; }
        double[] strength=new double[n], risk=new double[n];
        for (int i=0;i<n;i++) {
            Party p=all.get(i);
            strength[i]=p.estimate(true)*p.members.size();
            risk[i]=p.uncertainty();
        }
        int chosen=0;
        double best=Double.POSITIVE_INFINITY;
        boolean allSolo=n==a.size+b.size;
        boolean fiveSolo=allSolo&&n==10;
        for (int k=0;k<(fiveSolo?SOLO_SPLITS.length:1<<(n-1));k++) {
            int mask=fiveSolo?SOLO_SPLITS[k]:2*k+1;
            if(!fiveSolo&&allSolo&&Integer.bitCount(mask)!=a.size)continue;
            int count=0;
            double gap=-a.total-b.total, uncertainty=-a.uncertainty-b.uncertainty;
            for (int bits=mask;bits!=0;bits&=bits-1) {
                int i=Integer.numberOfTrailingZeros(bits);
                if (!allSolo) count+=all.get(i).members.size();
                gap+=2*strength[i];
                uncertainty+=2*risk[i];
            }
            // Solo masks already have the correct population by construction.
            if (!allSolo && count!=a.size) continue;
            double score=gap*gap+.0225*uncertainty*uncertainty;
            if (score<best) { best=score; chosen=mask; }
        }
        for (Team t:List.of(a,b)) {
            t.parties.clear();
            t.total=t.variance=t.uncertainty=t.size=0;
        }
        for (int i=0;i<n;i++) ((chosen&(1<<i))!=0?a:b).add(all.get(i),true);
    }

    // Merge outward from the anchor. Stop walking the index as soon as the lobby fills.
    // Equal distances favor the lower key, matching the stable ascending bucket sort.
    private static Iterable<Party> nearest(TreeMap<Double,LinkedHashMap<Integer,Party>> index,double center,double window){
        return ()->new Iterator<Party>(){
            Double lower=center,upper=index.higherKey(center);
            Iterator<Party> bucket=Collections.emptyIterator();
            public boolean hasNext(){
                while(!bucket.hasNext()){
                    if(lower!=null&&lower<center-window)lower=null;
                    if(upper!=null&&upper>center+window)upper=null;
                    if(lower==null&&upper==null)return false;
                    if(upper==null||lower!=null&&center-lower<=upper-center){
                        bucket=index.get(lower).values().iterator();
                        lower=index.lowerKey(lower);
                    }else{
                        bucket=index.get(upper).values().iterator();
                        upper=index.higherKey(upper);
                    }
                }
                return true;
            }
            public Party next(){
                if(!hasNext())throw new NoSuchElementException();
                return bucket.next();
            }
        };
    }

    private static List<Match> match(List<Party> queue,int now,int size,int maxPing,Policy policy,int limit,boolean competitive) {
        if (limit < 1) throw new IllegalArgumentException("Invalid match limit");
        if (size < 1 || maxPing < 0 || now < 0) throw new IllegalArgumentException();
        Objects.requireNonNull(policy);
        boolean adaptive = policy == Policy.ADAPTIVE || policy == Policy.UNASSISTED;
        var ids = new HashSet<Integer>();
        var active = new LinkedHashMap<Integer,Party>();
        var index = new TreeMap<Double, LinkedHashMap<Integer,Party>>();
        queue.stream().sorted(Comparator.comparingInt(Party::joined)).forEach(p -> {
            boolean eligible=p.joined<=now && p.members.size()<=size;
            for (Player member : p.members) {
                if (!ids.add(member.id)) throw new IllegalArgumentException("Duplicate player");
                if (member.ping>maxPing) eligible=false;
            }
            if (eligible) {
                // The roster check above makes the first player a unique, constant-time party key.
                int key=p.members.getFirst().id;
                active.put(key,p);
                index.computeIfAbsent(p.estimate(adaptive), k -> new LinkedHashMap<>()).put(key,p);
            }
        });

        var result = new ArrayList<Match>();
        for (Party anchor : List.copyOf(active.values())) {
            if (!active.containsKey(anchor.members.getFirst().id)) continue;
            double center = anchor.estimate(adaptive);
            double window = policy == Policy.ELO ? Double.POSITIVE_INFINITY :
                    90 + 60.0 * (now - anchor.joined) + (active.size() < 4L * size ? 350 : 0);
            Iterable<Party> candidates=policy==Policy.FIFO?active.values():nearest(index,center,window);
            Team a = new Team(), b = new Team();
            a.add(anchor, adaptive);
            for (Party p : candidates) {
                if (p == anchor) continue;
                Team first = a.size < b.size || (a.size == b.size && a.total <= b.total) ? a : b;
                Team second = first == a ? b : a;
                if (first.size + p.members.size() <= size) first.add(p, adaptive);
                else if (second.size + p.members.size() <= size) second.add(p, adaptive);
                if (a.size == size && b.size == size) {
                    if (competitive) optimize(a,b);
                    else if (adaptive || policy == Policy.PREVIOUS)
                        balance(a, b, adaptive);
                    double gap = (a.total - b.total) / size;
                    if (adaptive) {
                        // Logistic-normal approximation for independent rating errors.
                        double slope = Math.log(10) / (400.0 * size);
                        gap /= Math.sqrt(1 + Math.PI / 8 * slope * slope * (a.variance + b.variance));
                    }
                    result.add(new Match(a.parties, b.parties, probability(gap)));
                    if (result.size() == limit) return List.copyOf(result);
                    for (Team team : List.of(a, b)) {
                        for (Party chosen : team.parties) {
                            active.remove(chosen.members.getFirst().id);
                            double key = chosen.estimate(adaptive);
                            var bucket = index.get(key);
                            bucket.remove(chosen.members.getFirst().id);
                            if (bucket.isEmpty()) index.remove(key);
                        }
                    }
                    break;
                }
            }
        }
        return List.copyOf(result);
    }
}




