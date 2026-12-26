package mm;

import java.util.*;
import java.util.function.Predicate;
import static mm.Engine.*;

/** Review signals only. No identity, intent or probability of cheating is inferred. */
public final class Integrity {
    private Integrity() {}
    public static final int WINDOW=24, REVIEW=60;
    public enum Kind { SMURF, BOOST_RECIPIENT, BOOST_PROVIDER, DERANKING, WIN_TRADING, BEHAVIOR_CHANGE, REPORT_ANOMALY }
    public record Event(UUID game, boolean won, double chance, int priorGames, Telemetry.Role role,
                        int attempts, double rate, double expected, List<Integer> party, List<Integer> opponents,
                        List<Integer> carriedBy, List<Integer> carried, List<Integer> throwsAgainst) {
        boolean usable(){return role!=null && attempts>=8 && attempts<=100;}
        boolean strong(){return usable() && rate>=.70 && rate<.96 && rate-expected>=.15;}
        boolean weak(){return usable() && rate<=.40 && expected-rate>=.10;}
        boolean collapse(){return usable() && rate<=.15 && expected-rate>=.23;}
    }
    public record Signal(Kind kind,int points,Integer relatedPlayer,String reason,List<UUID> games) {}
    public record Assessment(int score,int gamesObserved,int usableReports,List<Signal> signals) {}

    // Only the selected role's opportunity counts are comparable. Missing
    // reports still advance the window but contribute no performance evidence.
    public static Map<Integer,Event> observe(UUID game,Match match,boolean aWon,Map<Integer,Telemetry.Stats> stats){
        var events=new TreeMap<Integer,Event>();
        for(boolean a:List.of(true,false)){
            var side=a?match.a():match.b();
            var other=a?match.b():match.a();
            var opponents=other.stream().flatMap(p->p.members().stream()).toList();
            var ids=opponents.stream().map(Player::id).sorted().toList();
            for(var party:side)for(var p:party.members()){
                var data=stats.get(p.id());
                var score=data==null?null:data.selected();
                var peers=party.members().stream().map(Player::id).filter(id->id!=p.id()).sorted().toList();
                double expected=opponents.stream().mapToDouble(o->probability(p.rating().mean()-o.rating().mean()))
                        .average().orElseThrow();
                events.put(p.id(),new Event(game,a==aWon,a?match.probability():1-match.probability(),
                        p.rating().games(),data==null?null:data.role(),score==null?0:score.attempts(),
                        score==null?0:(double)score.wins()/score.attempts(),expected,peers,ids,
                        new ArrayList<>(),new ArrayList<>(),new ArrayList<>()));
            }
        }
        for(var entry:events.entrySet()){
            int id=entry.getKey();
            Event e=entry.getValue();
            if(!e.won || !e.usable())continue;
            for(int peer:e.party){
                var partner=events.get(peer);
                if(e.strong() && partner.weak() && e.rate-partner.rate>=.38){
                    e.carried.add(peer);
                    partner.carriedBy.add(id);
                }
            }
            if(e.rate>=.4 && e.rate<.96)for(int opponent:e.opponents){
                var loser=events.get(opponent);
                if(loser.collapse() && loser.chance>=.35){
                    loser.throwsAgainst.add(id);
                    e.throwsAgainst.add(opponent);
                }
            }
        }
        return events;
    }

    private static List<Event> tail(List<Event> events,int n){
        return events.subList(Math.max(0,events.size()-n),events.size());
    }
    private static Signal signal(Kind kind,int points,Integer peer,String reason,List<Event> evidence){
        return new Signal(kind,Math.min(points,100),peer,reason,evidence.stream().map(Event::game).toList());
    }
    private static double mean(List<Event> events){
        return events.stream().mapToDouble(e->e.rate-e.expected).average().orElseThrow();
    }
    private static void pairs(List<Event> games,List<Signal> signals,Kind kind){
        boolean trading=kind==Kind.WIN_TRADING;
        var peers=new TreeSet<Integer>();
        for(var e:tail(games,4))peers.addAll(switch(kind){
            case WIN_TRADING -> e.throwsAgainst;
            case BOOST_PROVIDER -> e.carried;
            case BOOST_RECIPIENT -> e.carriedBy;
            default -> throw new IllegalArgumentException();
        });
        for(int peer:peers){
            var meetings=games.stream().filter(e->(trading?e.opponents:e.party).contains(peer)).toList();
            Predicate<Event> marked=switch(kind){
                case BOOST_PROVIDER -> e->e.carried.contains(peer);
                case BOOST_RECIPIENT -> e->e.carriedBy.contains(peer);
                default -> e->e.throwsAgainst.contains(peer);
            };
            var evidence=meetings.stream().filter(marked).toList();
            if(evidence.size()<4 || 4*evidence.size()<3*meetings.size())continue;
            // A rematch series with the same lineup is not independent evidence.
            if(evidence.stream().map(Event::opponents).distinct().count()<3)continue;
            if(trading){
                long wins=evidence.stream().filter(Event::won).count();
                boolean reciprocal=wins>=2 && evidence.size()-wins>=2;
                long ordinary=games.stream().filter(e->!e.opponents.contains(peer)&&e.usable()
                        && Math.abs(e.rate-e.expected)<.18).count();
                if(!reciprocal && (ordinary<3 || evidence.size()<5))continue;
                signals.add(signal(kind,65+4*evidence.size(),peer,reciprocal?
                        "Repeated opposing pair with unusually weak losses on both sides":
                        "Repeated opposing pair with unusually weak losses and ordinary play elsewhere",evidence));
            }else{
                signals.add(signal(kind,48+5*evidence.size(),peer,kind==Kind.BOOST_PROVIDER?
                        "Repeated strong wins alongside the same underperforming party member":
                        "Repeated weak performances in wins with the same strong party member",evidence));
            }
        }
    }

    /** Input is chronological. A clean or unreported match can age out an old signal. */
    public static Assessment evaluate(List<Event> history){
        var games=tail(history,WINDOW);
        var signals=new ArrayList<Signal>();
        var recent=tail(games,8);
        var strong=recent.stream().filter(e->e.priorGames<30 && e.won && e.chance<=.7 && e.strong()).toList();
        if(strong.size()>=5 && recent.stream().filter(Event::usable).count()>=6 &&
                strong.stream().map(Event::opponents).distinct().count()>=3 &&
                strong.stream().filter(e->e.party.isEmpty()).count()>=3)
            signals.add(signal(Kind.SMURF,40+5*strong.size(),null,
                    "Early repeated wins above opponent-adjusted expectations, including solo games",strong));
        var perfect=tail(games,5).stream().filter(e->e.usable() && e.rate==1).toList();
        if(perfect.size()>=3 && perfect.stream().filter(e->!e.won).count()>=2)
            signals.add(signal(Kind.REPORT_ANOMALY,45+6*perfect.size(),null,
                    "Repeated perfect reports despite team losses. Verify the data feed",perfect));
        if(games.size()>=10){
            var last=tail(games,5);
            for(var role:Telemetry.Role.values()){
                var prior=games.subList(0,games.size()-5).stream()
                        .filter(e->e.role==role && e.usable() && e.rate<1).toList();
                if(prior.size()<5)continue;
                double baseline=mean(prior);
                var losses=last.stream().filter(e->e.role==role && !e.won && e.chance>=.35 && e.collapse()).toList();
                if(losses.size()>=4 && baseline>=-.1 && baseline-mean(losses)>=.30)
                    signals.add(signal(Kind.DERANKING,45+7*losses.size(),null,
                            "Sharp same-role decline with repeated losses in competitive games",losses));
                var current=last.stream().filter(e->e.role==role && e.usable() && e.rate<1).toList();
                if(current.size()>=4 && Math.abs(mean(current)-baseline)>=.32){
                    double direction=Math.signum(mean(current)-baseline);
                    if(current.stream().allMatch(e->direction*(e.rate-e.expected-baseline)>=.20))
                        signals.add(signal(Kind.BEHAVIOR_CHANGE,60,null,
                                "Sustained change from the player's own baseline for "+role,current));
                }
            }
        }
        for(var kind:List.of(Kind.BOOST_PROVIDER,Kind.BOOST_RECIPIENT,Kind.WIN_TRADING))pairs(games,signals,kind);
        int highest=signals.stream().mapToInt(Signal::points).max().orElse(0);
        // Correlated pairs do not multiply risk. A decline and deranking
        // often refer to the same games, so only the strongest signal counts.
        return new Assessment(highest,games.size(),(int)games.stream().filter(Event::usable).count(),List.copyOf(signals));
    }
}

