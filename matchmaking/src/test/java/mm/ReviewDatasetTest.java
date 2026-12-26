package mm;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static mm.ReviewDataset.*;
import static mm.IntegrityReplay.*;
import static mm.Integrity.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class ReviewDatasetTest {
    @TempDir Path dir;
    final Path games=Path.of("phase16/games.jsonl");
    final String cutoff="2026-01-05T12:00:00Z";
    Path batch;
    List<Vote> blank=new ArrayList<>();
    @BeforeEach void setup()throws Exception{
        batch=dir.resolve("batch");
        prepare(games,cutoff,2,3,42,batch);
        rows(batch.resolve("ballot.jsonl"),Vote.class,blank::add);
    }
    Path fill(String name,List<Vote> tickets,Verdict verdict)throws Exception{
        Path file=Files.createTempFile(dir,"vote-",".jsonl");
        var lines=new ArrayList<String>();
        for(var t:tickets)lines.add(JSON.writeValueAsString(new Vote(t.ticket(),name,verdict,
                verdict==Verdict.FLAG?List.of(SMURF):List.of(),"evidence checked")));
        return Files.write(file,lines);
    }
    @Test void blindedSamplingAndCompatibleExport()throws Exception{
        var other=dir.resolve("other");
        prepare(games,cutoff,2,3,42,other);
        assertEquals(-1L,Files.mismatch(batch.resolve("evidence.jsonl"),other.resolve("evidence.jsonl")));
        var players=new HashSet<Integer>();
        var evidence=batch.resolve("evidence.jsonl");
        assertFalse(Files.readString(evidence).contains("signals"));
        rows(evidence,Evidence.class,e->{
            assertTrue(players.add(e.player()));
            assertEquals(e.game(),e.history().getLast().game());
        });
        assertEquals(5,players.size());
        var out=dir.resolve("out");
        var result=merge(games,batch,fill("a",blank,Verdict.CLEAN),fill("b",blank,Verdict.CLEAN),out,null);
        assertEquals(5,result.agreements());
        assertEquals(3,replay(games,out.resolve("labels.jsonl")).holdoutPlayers());
        assertEquals(replay(games,out.resolve("labels.jsonl")).baseline(),
                replay(out.resolve("games.jsonl"),out.resolve("labels.jsonl")).baseline());
        assertFalse(Files.readString(out.resolve("labels.jsonl")).contains("reviewer"));
        assertThrows(FileAlreadyExistsException.class,()->prepare(games,cutoff,2,3,42,batch));
    }
    @Test void onlyDisputesGoToThirdReviewer()throws Exception{
        var a=fill("first",blank,Verdict.CLEAN);
        var b=fill("second",blank,Verdict.CLEAN);
        var lines=Files.readAllLines(b);
        lines.set(0,lines.getFirst().replace("CLEAN","FLAG").replace("[]","[\"SMURF\"]"));
        Files.write(b,lines);
        var pending=dir.resolve("pending");
        assertEquals("NEEDS_ADJUDICATION",merge(games,batch,a,b,pending,null).status());
        assertFalse(Files.exists(pending.resolve("labels.jsonl")));
        assertEquals(1,Files.readAllLines(pending.resolve("ballot.jsonl")).size());
        var single=blank.subList(0,1);
        var out=dir.resolve("out");
        var reused=fill("FIRST",single,Verdict.FLAG);
        assertThrows(IllegalArgumentException.class,()->merge(games,batch,a,b,out,reused));
        var result=merge(games,batch,a,b,out,fill("judge",single,Verdict.FLAG));
        assertEquals(1,result.positiveCounts().get(SMURF));
        assertEquals(4,result.agreements());
        assertEquals("VALIDATED",result.status());
    }
    @Test void uncertainIsNeverClean()throws Exception{
        var out=dir.resolve("out");
        var result=merge(games,batch,fill("a",blank,Verdict.UNSURE),fill("b",blank,Verdict.UNSURE),out,null);
        assertEquals(5,result.excluded());
        assertEquals("NO_HOLDOUT",result.status());
        assertFalse(Files.exists(out.resolve("labels.jsonl")));
    }
    @Test void rejectsReuseMissingTicketsAndChangedSource()throws Exception{
        var a=fill("a",blank,Verdict.CLEAN);
        var b=fill("b",blank.subList(1,5),Verdict.CLEAN);
        var out=dir.resolve("out");
        assertThrows(IllegalArgumentException.class,()->merge(games,batch,a,a,out,null));
        assertThrows(IllegalArgumentException.class,()->merge(games,batch,a,b,out,null));
        Files.writeString(dir.resolve("changed"),Files.readString(games)+"\n");
        assertThrows(IllegalArgumentException.class,()->merge(dir.resolve("changed"),batch,a,b,out,null));
        var duplicate=fill("dup",Collections.nCopies(5,blank.getFirst()),Verdict.FLAG);
        assertThrows(java.io.IOException.class,()->merge(games,batch,a,duplicate,out,null));
        assertFalse(Files.exists(out));
    }
}
