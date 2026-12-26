package mm;

import java.io.*;
import java.util.Scanner;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ConsoleAppTest {
    private String session(String commands) {
        var output = new ByteArrayOutputStream();
        new ConsoleApp(new Scanner(commands.replace(' ', '\n')), new PrintStream(output)).run();
        return output.toString();
    }

    @Test void updatesAndRequeuesOnce() {
        String log = session("3 10 5 5 8 6 1 1 6 7 8 9");
        assertTrue(log.contains("queued 0 | active 1 | completed 0"));
        assertTrue(log.contains("Team A won"));
        assertTrue(log.contains("uncertainty 99.8"));
        assertTrue(log.contains("No active match"));
        assertTrue(log.contains("queued 10 | active 0 | completed 1"));
    }

    @Test void waitingDoesNotOverridePartyPing() {
        String log = session("2 2 1500 101 1500 40 3 8 0 5 8 9");
        assertTrue(log.contains("Ineligible group"));
        assertTrue(log.contains("No match"));
        assertTrue(log.contains("Time 10s | queued 10 | active 0"));
    }
}
