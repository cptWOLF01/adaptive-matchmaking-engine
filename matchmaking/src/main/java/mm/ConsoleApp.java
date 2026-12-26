package mm;

import java.io.PrintStream;
import java.util.*;
import static mm.Engine.*;

public final class ConsoleApp {
    private final Scanner input;
    private final PrintStream out;
    private final Random random = new Random(42);
    private final List<Party> queue = new ArrayList<>();
    private final Map<Integer, Player> roster = new LinkedHashMap<>();
    private Match current;
    private int now, completed;

    ConsoleApp(Scanner input, PrintStream out) {
        this.input = input;
        this.out = out;
    }

    public static void main(String[] args) {
        new ConsoleApp(new Scanner(System.in), System.out).run();
    }

    private String ask(String prompt) {
        out.print(prompt + " > ");
        out.flush();
        return input.nextLine().trim();
    }

    private int number(String prompt, int min, int max) {
        while (true) {
            try {
                int n = Integer.parseInt(ask(prompt));
                if (n >= min && n <= max) return n;
            } catch (NumberFormatException ignored) {
                // Repeat the same prompt for malformed input.
            }
            out.println("Enter a whole number from " + min + " to " + max);
        }
    }

    void run() {
        out.println("Adaptive 5v5 | 100 ms ping limit | session only");
        try {
            while (true) {
                out.println("\n1 Add solo    2 Add party    3 Generate solos    4 Queue");
                out.println("5 Find/show match    6 Result    7 Ratings    8 Stats    9 Exit    0 Wait 10s");
                switch (number("Choose", 0, 9)) {
                    case 1 -> add(1, false);
                    case 2 -> add(number("Party size (2-5)", 2, 5), false);
                    case 3 -> {
                        int count = number("How many players (1-100)", 1, 100);
                        for (int i = 0; i < count; i++) add(1, true);
                        out.println("Generated " + count + " players");
                    }
                    case 4 -> show(queue);
                    case 5 -> find();
                    case 6 -> finish();
                    case 7 -> roster.values().forEach(this::printPlayer);
                    case 8 -> out.printf("Time %ds | queued %d | active %d | completed %d%n",
                            now, queue.stream().mapToInt(p -> p.members().size()).sum(),
                            current == null ? 0 : 1, completed);
                    case 9 -> { return; }
                    case 0 -> out.println("Simulation time " + (now += 10) + "s");
                }
            }
        } catch (NoSuchElementException endOfInput) {
            out.println("Session ended");
        }
    }

    private void add(int count, boolean generate) {
        List<Player> members = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int id = roster.size() + 1;
            int mean = generate ? random.nextInt(1400, 1601) : number("P" + id + " rating", 0, 5000);
            int ping = generate ? random.nextInt(15, 91) : number("Ping in ms", 0, 5000);
            Player player = new Player(id, new Rating(mean, 100), ping);
            roster.put(id, player);
            members.add(player);
        }
        Party party = new Party(now, members);
        queue.add(party);
        if (!generate) show(List.of(party));
    }

    private void printPlayer(Player p) {
        out.printf(Locale.ROOT, "  P%d  rating %.1f  uncertainty %.1f  %d ms  games %d  evidence %.2f%s%n",
                p.id(), p.rating().mean(), p.rating().uncertainty(), p.ping(), p.rating().games(),
                p.rating().evidence(), p.rating().accelerating() ? "  accelerated calibration" : "");
    }

    private void show(List<Party> parties) {
        if (parties.isEmpty()) out.println("Queue empty");
        for (Party party : parties) {
            if (party.members().size() > 1) out.println("Party of " + party.members().size());
            if (party.members().stream().anyMatch(p -> p.ping() > 100))
                out.println("Ineligible group (ping exceeds 100 ms)");
            party.members().forEach(this::printPlayer);
        }
    }

    private void find() {
        if (current == null) {
            var games = match(queue, now, 5, 100, Policy.ADAPTIVE);
            if (games.isEmpty()) {
                out.println("No match. Check parties and ping, add players or advance time with 0.");
                return;
            }
            current = games.getFirst();
            queue.removeAll(current.a());
            queue.removeAll(current.b());
        }
        out.printf(Locale.ROOT, "Team A (%.1f%% predicted win)%n", current.probability() * 100);
        show(current.a());
        out.printf(Locale.ROOT, "Team B (%.1f%% predicted win)%n", (1 - current.probability()) * 100);
        show(current.b());
    }

    private void finish() {
        if (current == null) {
            out.println("No active match");
            return;
        }
        int choice = number("Winner (1 A, 2 B, 3 simulate)", 1, 3);
        boolean aWon = choice == 3 ? random.nextDouble() < current.probability() : choice == 1;
        out.println(aWon ? "Team A won" : "Team B won");
        double error = (aWon ? 1 : 0) - current.probability();
        update(current.a(), error);
        update(current.b(), -error);
        completed++;
        current = null;
        if (number("Requeue both teams as original parties? (1 yes, 0 no)", 0, 1) == 1)
            queue.addAll(returning);
        returning.clear();
    }

    private final List<Party> returning = new ArrayList<>();

    private void update(List<Party> team, double error) {
        for (Party party : team) {
            List<Player> updated = new ArrayList<>();
            for (Player p : party.members()) {
                Rating next = p.rating().update(Policy.ADAPTIVE, error, 5);
                Player player = new Player(p.id(), next, p.ping());
                roster.put(p.id(), player);
                updated.add(player);
                printPlayer(player);
            }
            returning.add(new Party(now, updated));
        }
    }
}
