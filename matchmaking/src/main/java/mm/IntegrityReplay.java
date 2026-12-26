package mm;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.core.JsonParser;
import java.io.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import static mm.Integrity.*;

/** Offline, one partition per replay. No database connections or live policy writes. */
public final class IntegrityReplay {
    private IntegrityReplay() {}
    static final ObjectMapper JSON=new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                    DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
                    DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
    enum Split { TUNE, HOLDOUT }
    enum Winner { A,B }
    record Game(UUID game,String finishedAt,Engine.Match teams,Winner winner,Map<Integer,Telemetry.Stats> stats){}
    record Label(int player,UUID game,Split split,List<Kind> expected){}
    record Sample(Label label,Assessment result){}
    record Counts(int tp,int fp,int tn,int fn,Double precision,Double recall,Double falsePositiveRate,Double f1){
        static Double ratio(int n,int d){return d==0?null:(double)n/d;}
        static Counts of(int tp,int fp,int tn,int fn){
            return new Counts(tp,fp,tn,fn,ratio(tp,tp+fp),ratio(tp,tp+fn),ratio(fp,fp+tn),ratio(2*tp,2*tp+fp+fn));
        }
    }
    record Evaluation(int threshold,Counts overall,Map<Kind,Counts> detectors){}
    record Issue(int player,UUID game,int score,List<Kind> missed,List<Signal> unexpected){}
    record Report(int gamesRead,int tuningPlayers,int holdoutPlayers,List<Evaluation> tuning,
                  Integer candidate,Evaluation baseline,Evaluation comparison,List<Issue> baselineErrors,
                  List<Issue> candidateErrors){}

    private static boolean detected(Sample s,int threshold,Kind kind){
        if(kind==null)return s.result.score()>=threshold;
        return s.result.signals().stream().anyMatch(signal->signal.kind()==kind && signal.points()>=threshold);
    }
    private static Counts counts(List<Sample> samples,int threshold,Kind kind){
        int tp=0,fp=0,tn=0,fn=0;
        for(var s:samples){
            boolean actual=kind==null?!s.label.expected.isEmpty():s.label.expected.contains(kind);
            if(detected(s,threshold,kind)){if(actual)tp++;else fp++;}
            else if(actual)fn++;else tn++;
        }
        return Counts.of(tp,fp,tn,fn);
    }
    static Evaluation evaluateAt(List<Sample> samples,int threshold){
        var detectors=new EnumMap<Kind,Counts>(Kind.class);
        for(var kind:Kind.values())detectors.put(kind,counts(samples,threshold,kind));
        return new Evaluation(threshold,counts(samples,threshold,null),detectors);
    }
    private static List<Issue> errors(List<Sample> samples,int threshold){
        var issues=new ArrayList<Issue>();
        for(var s:samples){
            var missed=s.label.expected.stream().filter(k->!detected(s,threshold,k)).toList();
            var unexpected=s.result.signals().stream().filter(x->x.points()>=threshold &&
                    !s.label.expected.contains(x.kind())).toList();
            if(!missed.isEmpty()||!unexpected.isEmpty())
                issues.add(new Issue(s.label.player,s.label.game,s.result.score(),missed,unexpected));
        }
        return issues;
    }

    static Map<Integer,Event> observeGame(Game g){
        var match=Objects.requireNonNull(g.teams);
        var ids=new HashSet<Integer>();
        for(var team:List.of(match.a(),match.b())){
            if(team.stream().mapToInt(p->p.members().size()).sum()!=5)
                throw new IllegalArgumentException("Expected five players per side");
            for(var party:team)for(var p:party.members())
                if(p.id()<1||!ids.add(p.id()))throw new IllegalArgumentException("Invalid or duplicate player");
        }
        if(g.winner==null||g.stats==null||!ids.containsAll(g.stats.keySet())||
                !(match.probability()>=0 && match.probability()<=1))
            throw new IllegalArgumentException("Invalid winner, roster telemetry or match odds");
        Telemetry.normalize(g.stats);
        return observe(g.game,match,g.winner==Winner.A,g.stats);
    }
    @FunctionalInterface interface Row<T>{void read(T value) throws IOException;}
    static <T> void rows(Path path,Class<T> type,Row<T> consume)throws IOException{
        try(var in=Files.newBufferedReader(path)){
            int number=0;
            for(String line;(line=in.readLine())!=null;){
                number++;
                if(number==1 && line.startsWith("\uFEFF"))line=line.substring(1);
                if(line.isBlank())continue;
                try {consume.read(JSON.readValue(line,type));}
                catch(Exception e){throw new IOException(path+" line "+number+": "+e.getMessage(),e);}
            }
        }
    }
    static Report replay(Path games,Path labels)throws IOException{
        var targets=new HashMap<Integer,Label>();
        rows(labels,Label.class,l->{
            if(l.player<1||l.game==null||l.split==null||l.expected==null||l.expected.contains(null)||
                    new HashSet<>(l.expected).size()!=l.expected.size()||targets.putIfAbsent(l.player,l)!=null)
                throw new IllegalArgumentException("Expected one explicit label per player with unique kinds");
        });
        var histories=new HashMap<Integer,List<Event>>();
        var seen=new HashSet<UUID>();
        var tune=new ArrayList<Sample>();
        var holdout=new ArrayList<Sample>();
        class StreamState {
            Instant previous,latestTune,firstHoldout;
            void read(Game g){
                var time=Instant.parse(g.finishedAt);
                if(previous!=null&&time.isBefore(previous)||g.game==null||!seen.add(g.game))
                    throw new IllegalArgumentException("Unordered or duplicate match");
                previous=time;
                for(var entry:observeGame(g).entrySet()){
                    int id=entry.getKey();
                    var label=targets.get(id);
                    if(label==null)continue;
                    var history=histories.computeIfAbsent(id,k->new ArrayList<>());
                    if(history.size()==WINDOW)history.removeFirst();
                    history.add(entry.getValue());
                    if(!label.game.equals(g.game))continue;
                    var sample=new Sample(label,evaluate(history));
                    if(label.split==Split.TUNE){
                        tune.add(sample);
                        latestTune=time;
                    }else{
                        holdout.add(sample);
                        if(firstHoldout==null)firstHoldout=time;
                    }
                    targets.remove(id);
                    histories.remove(id);
                }
            }
        }
        var state=new StreamState();
        rows(games,Game.class,state::read);
        if(!targets.isEmpty())throw new IOException("Unmatched player/game labels: "+targets.size());
        if(holdout.isEmpty())throw new IOException("At least one HOLDOUT label required");
        if(!tune.isEmpty()&&!state.latestTune.isBefore(state.firstHoldout))
            throw new IOException("All TUNE labels must precede HOLDOUT labels");
        var sweep=new ArrayList<Evaluation>();
        Evaluation best=null;
        for(int threshold=REVIEW;threshold<=100&&!tune.isEmpty();threshold++){
            var trial=evaluateAt(tune,threshold);
            sweep.add(trial);
            var c=trial.overall;
            if(c.tp+c.fn==0||c.tn+c.fp==0)continue;
            if(best==null||c.f1>best.overall.f1||c.f1.equals(best.overall.f1)&&c.fp<best.overall.fp)
                best=trial;
        }
        return new Report(seen.size(),tune.size(),holdout.size(),sweep,best==null?null:best.threshold,
                evaluateAt(holdout,REVIEW),best==null?null:evaluateAt(holdout,best.threshold),
                errors(holdout,REVIEW),best==null?List.of():errors(holdout,best.threshold));
    }
    public static void main(String[] args)throws IOException{
        if(args.length!=2)throw new IllegalArgumentException("Expected games.jsonl labels.jsonl");
        var result=replay(Path.of(args[0]),Path.of(args[1]));
        System.out.println(JSON.writerWithDefaultPrettyPrinter().writeValueAsString(result));
    }
}
