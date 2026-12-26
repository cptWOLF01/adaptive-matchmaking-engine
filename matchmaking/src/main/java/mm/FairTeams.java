package mm;

import java.util.*;
import static mm.Engine.*;

/** Repartition an already eligible lobby. Never change queue order or split a party. */
public final class FairTeams {
    private FairTeams(){}
    public record Quality(int solos,int largest,int pairs,double skill,double uncertainty,int ping){}
    public record Trial(Match candidate,int before,int after,boolean changed){}
    private static Quality quality(List<Party> team){
        int solos=0,largest=0,pairs=0,ping=0;
        double skill=0,risk=0;
        for(var p:team){
            int n=p.members().size();
            if(n==1)solos++;
            largest=Math.max(largest,n);
            pairs+=n*(n-1)/2;
            skill+=n*p.estimate(true);
            risk+=p.uncertainty();
            for(var m:p.members())ping+=m.ping();
        }
        return new Quality(solos,largest,pairs,skill,risk,ping);
    }
    private static int imbalance(Quality a,Quality b){
        return 3*Math.abs(a.solos-b.solos)+4*Math.abs(a.largest-b.largest)+Math.abs(a.pairs-b.pairs);
    }
    public static Trial propose(Match base){
        var left=quality(base.a());
        var right=quality(base.b());
        int before=imbalance(left,right),best=before;
        var winner=base;
        if(before==0)return new Trial(base,0,0,false);
        var parties=new ArrayList<>(base.a());
        parties.addAll(base.b());
        // One premade always faces solos. Reassigning solos cannot improve its composition.
        if(parties.stream().filter(p->p.members().size()>1).count()<2)
            return new Trial(base,before,before,false);
        double variance=0;
        for(var party:parties)for(var p:party.members())variance+=Math.pow(p.rating().uncertainty(),2);
        double scale=5*Math.sqrt(1+Math.PI/8*Math.pow(Math.log(10)/2000,2)*variance);
        double bestGap=Double.POSITIVE_INFINITY;
        // Fix the first party on A to eliminate mirrored duplicates.
        for(int mask=1;mask<(1<<parties.size());mask+=2){
            var a=new ArrayList<Party>();
            var b=new ArrayList<Party>();
            int size=0;
            for(int i=0;i<parties.size();i++){
                var p=parties.get(i);
                if((mask&(1<<i))!=0){a.add(p);size+=p.members().size();}
                else b.add(p);
            }
            if(size!=5)continue;
            var x=quality(a);
            var y=quality(b);
            int penalty=imbalance(x,y);
            if(penalty>=before||penalty>best||
                    Math.abs(x.solos-y.solos)>Math.abs(left.solos-right.solos)||
                    Math.abs(x.largest-y.largest)>Math.abs(left.largest-right.largest)||
                    Math.abs(x.uncertainty-y.uncertainty)>Math.abs(left.uncertainty-right.uncertainty)+100||
                    Math.abs(x.ping-y.ping)>Math.abs(left.ping-right.ping)+25)continue;
            double chance=probability((x.skill-y.skill)/scale);
            double gap=Math.abs(chance-.5);
            if(gap>Math.abs(base.probability()-.5)+.01||gap>.1||penalty==best&&gap>=bestGap)continue;
            bestGap=gap;
            best=penalty;
            winner=new Match(a,b,chance);
        }
        return new Trial(winner,before,best,winner!=base);
    }
}

