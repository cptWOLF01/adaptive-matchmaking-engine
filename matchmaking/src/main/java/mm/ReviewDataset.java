package mm;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.time.Instant;
import java.util.*;
import static mm.IntegrityReplay.*;
import mm.Integrity.Kind;

/** Coordinator-side offline collection. Only blind packets leave the coordinator. */
public final class ReviewDataset {
    private ReviewDataset(){}
    record Plan(String sha256,String cutoff,int tune,int holdout,long seed){}
    record Target(UUID ticket,int player,UUID game,Split split){}
    record Evidence(UUID ticket,int player,UUID game,List<Game> history){}
    enum Verdict { CLEAN, FLAG, UNSURE }
    record Vote(UUID ticket,String reviewer,Verdict verdict,List<Kind> kinds,String note){}
    record Ballot(String reviewer,Map<UUID,Vote> votes){}
    record Resolution(Target target,String source,Vote first,Vote second,Vote third){}
    record Summary(String status,String sha256,int cases,int agreements,int disagreements,
                   int excluded,int tune,int holdout,Map<Kind,Integer> positiveCounts){}
    private static void check(boolean valid,String message){
        if(!valid)throw new IllegalArgumentException(message);
    }
    private static String hash(Path path)throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");
        try(var input=new DigestInputStream(Files.newInputStream(path),digest)){
            input.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }
    private static void write(Path file,Collection<?> values)throws IOException{
        try(var writer=Files.newBufferedWriter(file,StandardOpenOption.CREATE_NEW)){
            for(var value:values){
                writer.write(JSON.writeValueAsString(value));
                writer.newLine();
            }
        }
    }
    // Reserve enough shared players for both periods even if one pool is small.
    static List<Target> sample(Path games,Plan plan)throws IOException{
        check(plan.tune>=0&&plan.holdout>0,"Require nonnegative tuning and positive holdout counts");
        var cutoff=Instant.parse(plan.cutoff);
        var early=new TreeMap<Integer,UUID>();
        var late=new TreeMap<Integer,UUID>();
        var seen=new HashSet<UUID>();
        class Timeline {
            Instant previous;
            void add(Game game){
                var time=Instant.parse(game.finishedAt());
                check(game.game()!=null&&seen.add(game.game())&&(previous==null||!time.isBefore(previous)),
                        "Duplicate or unordered game");
                previous=time;
                var period=time.isBefore(cutoff)?early:late;
                for(int id:observeGame(game).keySet())period.put(id,game.game());
            }
        }
        rows(games,Game.class,new Timeline()::add);
        check(early.size()>=plan.tune&&late.size()>=plan.holdout,"Insufficient players in period");
        var random=new Random(plan.seed);
        var pool=new ArrayList<>(early.keySet());
        Collections.shuffle(pool,random);
        int sharedBudget=late.size()-plan.holdout;
        var selected=new ArrayList<Target>();
        for(int id:pool){
            if(selected.size()==plan.tune)break;
            if(late.containsKey(id)){
                if(sharedBudget==0)continue;
                sharedBudget--;
                late.remove(id);
            }
            selected.add(target(plan,id,early.get(id),Split.TUNE));
        }
        check(selected.size()==plan.tune,"Insufficient distinct players across periods");
        pool=new ArrayList<>(late.keySet());
        Collections.shuffle(pool,random);
        for(int id:pool.subList(0,plan.holdout))selected.add(target(plan,id,late.get(id),Split.HOLDOUT));
        Collections.shuffle(selected,random);
        return selected;
    }
    private static Target target(Plan plan,int player,UUID game,Split split){
        String key=plan+"|"+player+"|"+game+"|"+split;
        return new Target(UUID.nameUUIDFromBytes(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)),player,game,split);
    }
    private static Map<Integer,List<Game>> histories(Path games,List<Target> selected)throws IOException{
        var targets=new HashMap<Integer,Target>();
        var histories=new HashMap<Integer,List<Game>>();
        for(var t:selected)targets.put(t.player,t);
        rows(games,Game.class,g->{
            for(int id:observeGame(g).keySet()){
                var t=targets.get(id);
                if(t==null)continue;
                var history=histories.computeIfAbsent(id,k->new ArrayList<>());
                if(history.size()==Integrity.WINDOW)history.removeFirst();
                history.add(g);
                if(g.game().equals(t.game))targets.remove(id);
            }
        });
        check(targets.isEmpty(),"Missing selected games");
        return histories;
    }
    private static void packet(Path games,List<Target> selected,Path dir)throws IOException{
        var histories=histories(games,selected);
        write(dir.resolve("evidence.jsonl"),selected.stream()
                .map(t->new Evidence(t.ticket,t.player,t.game,histories.get(t.player))).toList());
        write(dir.resolve("ballot.jsonl"),selected.stream()
                .map(t->new Vote(t.ticket,"",null,List.of(),"")).toList());
    }
    static void prepare(Path games,String cutoff,int tune,int holdout,long seed,Path dir)throws Exception{
        var plan=new Plan(hash(games),cutoff,tune,holdout,seed);
        var selected=sample(games,plan);
        Files.createDirectory(dir);
        packet(games,selected,dir);
        check(hash(games).equals(plan.sha256),"Match export changed during preparation");
        write(dir.resolve("plan.json"),List.of(plan));
    }
    private static Ballot ballot(Path file,List<Target> cases)throws IOException{
        var required=new HashSet<UUID>();
        for(var t:cases)required.add(t.ticket);
        var votes=new HashMap<UUID,Vote>();
        var names=new HashSet<String>();
        rows(file,Vote.class,v->{
            check(required.remove(v.ticket),"Duplicate or unexpected ticket");
            check(v.reviewer!=null&&v.reviewer.matches("[a-zA-Z0-9_-]{1,64}"),"Invalid reviewer ID");
            names.add(v.reviewer.toLowerCase(Locale.ROOT));
            check(v.verdict!=null&&v.kinds!=null&&!v.kinds.contains(null)&&
                    new HashSet<>(v.kinds).size()==v.kinds.size()&&
                    (v.verdict==Verdict.FLAG)==!v.kinds.isEmpty(),"Only FLAG requires one or more unique kinds");
            check(v.note!=null&&!v.note.isBlank()&&v.note.length()<=500,"Require rationale of 1-500 characters");
            votes.put(v.ticket,v);
        });
        check(required.isEmpty()&&names.size()==1,"Expected one reviewer and every assigned ticket");
        return new Ballot(names.iterator().next(),votes);
    }
    private static boolean agree(Vote a,Vote b){
        return a.verdict==b.verdict&&Set.copyOf(a.kinds).equals(Set.copyOf(b.kinds));
    }
    static Summary merge(Path games,Path batch,Path first,Path second,Path out,Path third)throws Exception{
        var plan=JSON.readValue(Files.readString(batch.resolve("plan.json")),Plan.class);
        check(hash(games).equals(plan.sha256),"Use the original match export");
        var selected=sample(games,plan);
        var a=ballot(first,selected);
        var b=ballot(second,selected);
        check(!a.reviewer.equals(b.reviewer),"Two independent reviewers required");
        var disputes=selected.stream().filter(t->!agree(a.votes.get(t.ticket),b.votes.get(t.ticket))).toList();
        Ballot judge=null;
        if(third!=null){
            check(!disputes.isEmpty(),"No disputed cases");
            judge=ballot(third,disputes);
            check(!Set.of(a.reviewer,b.reviewer).contains(judge.reviewer),"Independent adjudicator required");
        }
        var audit=new ArrayList<Resolution>();
        var labels=new ArrayList<Label>();
        var counts=new EnumMap<Kind,Integer>(Kind.class);
        int excluded=0,tune=0;
        for(var t:selected){
            var left=a.votes.get(t.ticket);
            var right=b.votes.get(t.ticket);
            boolean consensus=agree(left,right);
            Vote ruling=consensus||judge==null?null:judge.votes.get(t.ticket);
            Vote finalVote=consensus?left:ruling;
            audit.add(new Resolution(t,consensus?"AGREED":ruling==null?"PENDING":"ADJUDICATED",left,right,ruling));
            if(finalVote==null)continue;
            if(finalVote.verdict==Verdict.UNSURE){excluded++;continue;}
            var expected=finalVote.kinds.stream().sorted().toList();
            expected.forEach(k->counts.merge(k,1,Integer::sum));
            labels.add(new Label(t.player,t.game,t.split,expected));
            if(t.split==Split.TUNE)tune++;
        }
        boolean pending=!disputes.isEmpty()&&judge==null;
        int holdout=labels.size()-tune;
        var summary=new Summary(pending?"NEEDS_ADJUDICATION":holdout==0?"NO_HOLDOUT":"VALIDATED",
                plan.sha256,selected.size(),selected.size()-disputes.size(),disputes.size(),excluded,tune,holdout,counts);
        Files.createDirectory(out);
        write(out.resolve("audit.jsonl"),audit);
        if(pending)packet(games,disputes,out);
        else if(holdout>0){
            Path candidate=out.resolve("unvalidated.tmp");
            write(candidate,labels);
            var included=new HashSet<Integer>();
            for(var l:labels)included.add(l.player());
            var keep=new HashSet<UUID>();
            histories(games,selected.stream().filter(t->included.contains(t.player)).toList())
                    .values().forEach(history->history.forEach(g->keep.add(g.game())));
            var subset=out.resolve("games.jsonl");
            try(var writer=Files.newBufferedWriter(subset,StandardOpenOption.CREATE_NEW)){
                rows(games,Game.class,g->{
                    if(keep.contains(g.game())){
                        writer.write(JSON.writeValueAsString(g));
                        writer.newLine();
                    }
                });
            }
            var report=replay(subset,candidate);
            check(hash(games).equals(plan.sha256),"Match export changed during validation");
            write(out.resolve("report.json"),List.of(report));
            Files.move(candidate,out.resolve("labels.jsonl"));
        }
        write(out.resolve("summary.json"),List.of(summary));
        return summary;
    }
    public static void main(String[] args)throws Exception{
        if(args.length==7&&args[0].equals("prepare")){
            prepare(Path.of(args[1]),args[2],Integer.parseInt(args[3]),Integer.parseInt(args[4]),
                    Long.parseLong(args[5]),Path.of(args[6]));
            System.out.println("Prepared evidence and blank ballot in "+args[6]);
        }else if((args.length==6||args.length==7)&&args[0].equals("merge")){
            var result=merge(Path.of(args[1]),Path.of(args[2]),Path.of(args[3]),Path.of(args[4]),
                    Path.of(args[5]),args.length==7?Path.of(args[6]):null);
            System.out.println(JSON.writeValueAsString(result));
            if(!result.status.equals("VALIDATED"))System.exit(2);
        }else throw new IllegalArgumentException("""
                prepare games.jsonl cutoffUTC tuneCount holdoutCount seed newBatchDir
                merge games.jsonl batchDir first.jsonl second.jsonl newOutputDir [adjudicator.jsonl]
                """);
    }
}
