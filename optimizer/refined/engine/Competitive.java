package mm;

import java.util.*;
import java.util.function.IntFunction;
import static mm.Engine.*;

/** Single-owner rating period. Only completed games advance roster history. */
public final class Competitive {
    public record History(int games, double offset) {}
    public History history(Party p) { return history.get(key(p)); }
    public void restore(Party p,int games,double offset) {
        history.put(key(p),new History(games,offset));
    }
    private final Map<List<Integer>,History> history = new HashMap<>();
    private int repeats;

    public int repeats() { return repeats; }

    public static List<Integer> key(Party party) {
        return party.members().stream().map(Player::id).sorted().toList();
    }

    public static Rating returning(Rating prior, int days) {
        if (days < 14) return prior;
        double uncertainty = Math.min(350, Math.hypot(prior.uncertainty(), 14*Math.sqrt(days)));
        return new Rating(prior.mean(), uncertainty, prior.evidence()*Math.exp(-days/14.), prior.games());
    }

    public Party project(Party party) {
        History h = party.members().size()>1 ? history.get(key(party)) : null;
        double bonus = h == null ? 0 : h.offset * h.games/(h.games+4.);
        // Engine already credits 20 points per additional teammate. Add a
        // coordination prior in the projected snapshot only, separate from learned history.
        double coordination=20.0*(party.members().size()-1);
        var members = new ArrayList<Player>();
        for (Player p : party.members()) {
            Rating r = p.rating();
            double mean = r.mean()+bonus+coordination-.5*Math.max(0,p.ping()-40);
            members.add(new Player(p.id(),new Rating(mean,r.uncertainty(),r.evidence(),r.games()),p.ping()));
        }
        return new Party(party.joined(),members);
    }

    private record Change(Rating prior, Rating posterior, double delta) {}

    /** Read unprojected priors. Normalize absolute moves so gains equal losses. */
    public Map<Integer,Rating> finish(Match game, boolean aWon, IntFunction<Rating> priors) {
        var changes = new LinkedHashMap<Integer,Change>();
        double net=0, volume=0;
        int size=game.a().stream().mapToInt(p->p.members().size()).sum();
        for (var team : List.of(game.a(),game.b())) {
            double residual=((aWon?1:0)-game.probability())*(team==game.a()?1:-1);
            for (Party party : team) {
                int shared=0;
                if (party.members().size()>1) {
                    var ids=key(party);
                    History h=history.getOrDefault(ids,new History(0,0));
                    shared=h.games;
                    if (shared>0) repeats++;
                    history.put(ids,new History(shared+1,Math.clamp(.95*h.offset+14*residual,-60,90)));
                }
                double max=party.members().stream().mapToDouble(p->p.rating().uncertainty()).max().orElseThrow();
                for (Player player : party.members()) {
                    Rating r=priors.apply(player.id());
                    // Repeated results with a less certain teammate provide weaker individual evidence.
                    double exposure=Math.min(1,shared/4.)*Math.clamp((max-r.uncertainty())/100,0,1);
                    double credit=1-.9*exposure;
                    Rating next=r.update(Policy.ADAPTIVE,residual*credit,size);
                    double delta=next.mean()-r.mean();
                    changes.put(player.id(),new Change(r,next,delta));
                    net+=delta;
                    volume+=Math.abs(delta);
                }
            }
        }
        var result=new HashMap<Integer,Rating>();
        double correction=volume==0?0:net/volume;
        double peak=0;
        for (Change c:changes.values())
            peak=Math.max(peak,Math.abs(c.delta-correction*Math.abs(c.delta)));
        double scale=115/Math.max(115,peak);
        changes.forEach((id,c)->{
            Rating n=c.posterior;
            double shift=scale*(c.delta-correction*Math.abs(c.delta));
            result.put(id,new Rating(c.prior.mean()+shift,n.uncertainty(),n.evidence(),n.games()));
        });
        return result;
    }
}


