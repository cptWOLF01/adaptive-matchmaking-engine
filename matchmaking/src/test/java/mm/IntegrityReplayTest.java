package mm;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static mm.IntegrityReplay.*;
import static mm.Integrity.Kind.*;

class IntegrityReplayTest {
    @TempDir Path dir;
    final Path games=Path.of("phase16/games.jsonl"),labels=Path.of("phase16/labels.jsonl");
    Path edit(Path file,String from,String to)throws IOException{
        return Files.writeString(dir.resolve(file.getFileName()),Files.readString(file).replace(from,to));
    }
    @Test void thresholdUsesEarlierLabelsAndReportsBothKindsOfError()throws Exception{
        var report=replay(games,labels);
        assertEquals(5,report.gamesRead());
        assertEquals(41,report.tuning().size());
        assertEquals(64,report.candidate());
        assertEquals(Counts.of(1,1,0,1),report.baseline().overall());
        assertEquals(Counts.of(1,0,1,1),report.comparison().overall());
        assertEquals(4,report.baselineErrors().getFirst().player());
        assertEquals(3,report.baselineErrors().getFirst().unexpected().getFirst().games().size());
        assertEquals(List.of(SMURF),report.candidateErrors().getFirst().missed());
        assertNull(report.baseline().detectors().get(SMURF).precision());
        assertEquals(0.0,report.baseline().detectors().get(SMURF).recall());
        assertEquals(report.candidate(),replay(games,edit(labels,"SMURF","DERANKING")).candidate());
    }
    @Test void missingClassOrNoTuningCannotRecommend()throws Exception{
        assertNull(replay(games,edit(labels,"TUNE","HOLDOUT")).candidate());
        assertNull(replay(games,edit(labels,"[\"REPORT_ANOMALY\"]","[]")).candidate());
    }
    @Test void invalidInputsCannotSilentlyChangeMetrics()throws Exception{
        assertThrows(IOException.class,()->replay(games,edit(labels,"\"player\":2","\"player\":1")));
        assertThrows(IOException.class,()->replay(games,edit(labels,"\"player\":2","\"player\":999")));
        assertThrows(IOException.class,()->replay(games,edit(labels,"000000000004","000000000005")));
        assertThrows(IOException.class,()->replay(edit(games,"000000000001","000000000002"),labels));
        assertThrows(IOException.class,()->replay(edit(games,"01-01","01-08"),labels));
        assertThrows(IOException.class,()->replay(edit(games,"\"1\":{","\"999\":{"),labels));
        assertThrows(IOException.class,()->replay(edit(games,"\"id\":1,","\"id\":2,"),labels));
    }
    @Test void wrongReasonCountsAsBothDetectorErrors(){
        var id=UUID.randomUUID();
        var sample=new Sample(new Label(1,id,Split.HOLDOUT,List.of(SMURF)),
            new Integrity.Assessment(70,6,6,List.of(new Integrity.Signal(DERANKING,70,null,"test",List.of(id)))));
        var report=evaluateAt(List.of(sample),60);
        assertEquals(1,report.overall().tp());
        assertEquals(1,report.detectors().get(SMURF).fn());
        assertEquals(1,report.detectors().get(DERANKING).fp());
    }
}
