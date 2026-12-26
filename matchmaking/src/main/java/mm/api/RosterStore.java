package mm.api;

import java.util.*;
import mm.Competitive;
import static mm.Engine.*;
import org.springframework.jdbc.core.JdbcTemplate;

final class RosterStore {
    private final JdbcTemplate db;
    RosterStore(JdbcTemplate db) { this.db=db; }

    private static String key(Party p) { return Competitive.key(p).toString(); }

    Competitive load(List<Party> parties) {
        var model=new Competitive();
        var groups=new HashMap<String,Party>();
        for (Party p:parties) if(p.members().size()>1) groups.put(key(p),p);
        if (!groups.isEmpty())
            db.query("select roster,games,bonus from party_history where roster=any(?::text[])",
                (org.springframework.jdbc.core.RowCallbackHandler) rs->{
                    Party p=groups.get(rs.getString(1));
                    model.restore(p,rs.getInt(2),rs.getDouble(3));
                },new org.springframework.jdbc.support.SqlArrayValue("text",groups.keySet().toArray()));
        return model;
    }

    // Each player can have only one active game. Results take the game lock first.
    void save(Competitive model,List<Party> parties) {
        for (Party p:parties) if (p.members().size()>1) {
            var h=model.history(p);
            db.update("""
                    insert into party_history(roster,games,bonus) values(?,?,?)
                    on conflict(roster) do update set games=excluded.games,bonus=excluded.bonus
                    """,key(p),h.games(),h.offset());
        }
    }
}
