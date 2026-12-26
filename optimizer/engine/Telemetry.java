package mm;

import java.util.*;

public final class Telemetry {
    private Telemetry() {}
    public enum Role { DUELIST, SUPPORT, OBJECTIVE }
    public record Stats(Role role, Performance.Score duels, Performance.Score assists,
                        Performance.Score objectives) {
        public Performance.Score selected() {
            if (role==null) throw new IllegalArgumentException("Missing role");
            return switch(role) {
                case DUELIST -> duels;
                case SUPPORT -> assists;
                case OBJECTIVE -> objectives;
            };
        }
    }

    // Use comparable contested opportunities only. Never reward absolute event volume.
    public static Map<Integer,Performance.Score> normalize(Map<Integer,Stats> stats) {
        return normalize(stats,new HashMap<>());
    }

    public static Map<Integer,Performance.Score> normalize(Map<Integer,Stats> stats,Map<Integer,Integer> streaks) {
        var scores=new HashMap<Integer,Performance.Score>();
        for (var entry:stats.entrySet()) {
            if (entry.getValue()==null) throw new IllegalArgumentException("Missing stats");
            var score=entry.getValue().selected();
            if (score==null || score.attempts()<4 || score.attempts()>100) continue;
            // Missing events cannot clear the streak. Resume on an ordinary valid report.
            int id=entry.getKey();
            int streak=score.wins()==score.attempts()?Math.min(3,1+streaks.getOrDefault(id,0)):0;
            streaks.put(id,streak);
            if (streak==3) continue;
            // Discount perfect reports, which can also occur legitimately.
            if (score.wins()==0 || score.wins()==score.attempts())
                score=new Performance.Score(score.wins()==0?1:5,6);
            scores.put(entry.getKey(),score);
        }
        return scores;
    }
}
