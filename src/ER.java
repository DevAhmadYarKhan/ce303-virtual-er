import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/** Owns the patient journeys and makes all admission decisions in arrival order. */
public final class ER {
    enum Stage { AWAITING_TRIAGE, TRIAGING, LIMBO, INVESTIGATING, COMPLETE }

    static final class Visit {
        final long id;
        final Patient patient;
        final long arrived;
        Stage stage;
        long since;
        long limboNanos;
        Condition.Outcome outcome;

        Visit(long id, Patient patient, long now) {
            this.id = id;
            this.patient = patient;
            arrived = now;
        }
    }

    private static final class Wing {
        final int capacity;
        final ArrayDeque<Visit> waiting = new ArrayDeque<>();
        int occupied;

        Wing(int capacity) {
            this.capacity = capacity;
        }
    }

    // Retain completed visits for the dashboard and use a separate index for active identities.
    private final Map<Long, Visit> visits = new LinkedHashMap<>();
    private final Map<Patient.Identity, Long> active = new HashMap<>();
    private final Map<Condition.Wing, Wing> wings = new EnumMap<>(Condition.Wing.class);
    private final List<String> events = new ArrayList<>();
    private final ScheduledExecutorService doctors = Executors.newScheduledThreadPool(15);
    private final ServerSocket listener;
    private long nextId = 1;
    private boolean triageConnected;
    private boolean triageDone;
    private boolean closing;

    private ER(ServerSocket listener) {
        this.listener = listener;
        wings.put(Condition.Wing.MAJORS, new Wing(5));
        wings.put(Condition.Wing.MINORS, new Wing(10));
    }

    public static void main(String[] args) {
        try (ServerSocket listener = Wire.listen(Wire.ER_PORT)) {
            new ER(listener).serve();
        } catch (IOException error) {
            System.err.println("ER: " + error.getMessage());
            System.exit(1);
        }
    }

    private void serve() throws IOException {
        System.out.println("ER listening on port " + Wire.ER_PORT);
        Dashboard dashboard = new Dashboard();
        try (ExecutorService clients = Executors.newVirtualThreadPerTaskExecutor();
                ScheduledExecutorService display = Executors.newSingleThreadScheduledExecutor()) {
            display.scheduleAtFixedRate(() -> dashboard.render(snapshot(), false), 0, 1,
                    TimeUnit.SECONDS);
            while (true) {
                try {
                    Socket socket = listener.accept();
                    clients.submit(() -> handle(socket));
                } catch (SocketException error) {
                    if (!listener.isClosed()) {
                        throw error;
                    }
                    break;
                }
            }
        } finally {
            doctors.shutdownNow();
        }
        dashboard.render(snapshot(), true);
        printReport();
    }

    private void handle(Socket socket) {
        try (socket; Wire wire = new Wire(socket)) {
            socket.setSoTimeout(3000);
            String[] request = wire.receive();
            if (request == null) {
                return;
            }
            if (request.length == 1 && request[0].equals("TRIAGE")) {
                serveTriage(socket, wire);
            } else {
                reply(wire, request, false);
            }
        } catch (IOException error) {
            System.err.println("ER connection: " + error.getMessage());
        }
    }

    private void serveTriage(Socket socket, Wire wire) throws IOException {
        synchronized (this) {
            if (triageConnected || closing) {
                wire.send("ERROR\tER already has a Triage session or is closing");
                return;
            }
            triageConnected = true;
        }

        try {
            socket.setSoTimeout(0);
            wire.send("OK");
            String[] request;
            while ((request = wire.receive()) != null) {
                if (reply(wire, request, true).equals("OK") && request[0].equals("DONE")) {
                    return;
                }
            }
        } finally {
            synchronized (this) {
                if (!triageDone) {
                    System.err.println("ER: Triage disconnected before sending DONE");
                    closing = true;
                    listener.close();
                }
            }
        }
    }

    private String reply(Wire wire, String[] request, boolean fromTriage) throws IOException {
        String response;
        try {
            response = process(request, fromTriage);
        } catch (IllegalArgumentException | IllegalStateException error) {
            response = "ERROR\t" + error.getMessage().replaceAll("\\p{Cntrl}", " ");
        }
        wire.send(response);
        return response;
    }

    /** The same lock orders both arrival routes and the final shutdown decision. */
    private synchronized String process(String[] request, boolean fromTriage) {
        if (closing) {
            throw new IllegalStateException("ER is closed");
        }

        if (!fromTriage) {
            if (request[0].equals("AMBULANCE")) {
                return register(Wire.patient(request), false);
            }
            throw new IllegalArgumentException("Expected an ambulance request");
        }

        long now = System.nanoTime();
        switch (request[0]) {
            case "REGISTER":
                return register(Wire.patient(request), true);
            case "START":
                transition(requireVisit(Wire.id(request), Stage.AWAITING_TRIAGE), Stage.TRIAGING, now);
                break;
            case "HANDOFF":
                admitToWing(requireVisit(Wire.id(request), Stage.TRIAGING), now);
                break;
            case "DONE":
                Wire.requireFields(request, 1);
                if (visits.values().stream().anyMatch(visit ->
                        visit.stage == Stage.AWAITING_TRIAGE || visit.stage == Stage.TRIAGING)) {
                    throw new IllegalStateException("Triage still has pending patients");
                }
                triageDone = true;
                closeIfFinished();
                break;
            default:
                throw new IllegalArgumentException("Unknown Triage command");
        }
        return "OK";
    }

    private String register(Patient patient, boolean fromTriage) {
        if (active.containsKey(patient.identity())) {
            return "DUPLICATE";
        }

        long now = System.nanoTime();
        Visit visit = new Visit(nextId++, patient, now);
        visits.put(visit.id, visit);
        active.put(patient.identity(), visit.id);
        if (fromTriage) {
            transition(visit, Stage.AWAITING_TRIAGE, now);
        } else {
            admitToWing(visit, now);
        }
        return "ACCEPTED\t" + visit.id;
    }

    private Visit requireVisit(long id, Stage expected) {
        Visit visit = visits.get(id);
        if (visit == null || visit.stage != expected) {
            throw new IllegalArgumentException("Patient " + id + " is not in " + expected);
        }
        return visit;
    }

    /** Both arrival routes enter the same queue when their assigned wing is full. */
    private void admitToWing(Visit visit, long now) {
        Wing wing = wings.get(visit.patient.condition().wing);
        if (wing.occupied == wing.capacity) {
            wing.waiting.addLast(visit);
            transition(visit, Stage.LIMBO, now);
        } else {
            startInvestigation(visit, wing, now);
        }
    }

    private void startInvestigation(Visit visit, Wing wing, long now) {
        if (visit.stage == Stage.LIMBO) {
            visit.limboNanos = now - visit.since;
        }
        wing.occupied++;
        transition(visit, Stage.INVESTIGATING, now);
        int duration = visit.patient.condition().seconds(ThreadLocalRandom.current());
        // Schedule completion so the socket handler can return while investigation continues.
        doctors.schedule(() -> complete(visit, wing), duration, TimeUnit.SECONDS);
    }

    private synchronized void complete(Visit visit, Wing wing) {
        if (closing) {
            return;
        }
        long now = System.nanoTime();
        visit.outcome = visit.patient.condition().outcome(ThreadLocalRandom.current());
        transition(visit, Stage.COMPLETE, now);
        active.remove(visit.patient.identity());
        wing.occupied--;

        // Give the free cubicle to the oldest waiting patient before another arrival can take it.
        Visit next = wing.waiting.pollFirst();
        if (next != null) {
            startInvestigation(next, wing, now);
        }
        closeIfFinished();
    }

    private void transition(Visit visit, Stage stage, long now) {
        visit.stage = stage;
        visit.since = now;
        events.add("%s #%d %s %s t=%.3fs%s".formatted(Instant.now(), visit.id,
                visit.patient.condition().wing, stage, (now - visit.arrived) / 1e9,
                visit.outcome == null ? "" : " " + visit.outcome.label));
    }

    /** Keep accepting ambulances until triage is finished and every active visit has ended. */
    private void closeIfFinished() {
        if (triageDone && active.isEmpty()) {
            closing = true;
            try {
                listener.close();
            } catch (IOException error) {
                System.err.println("ER could not close its listener: " + error.getMessage());
            }
        }
    }

    /** Copy rows under the lock so terminal writes never hold up an admission. */
    private synchronized List<Dashboard.Row> snapshot() {
        long now = System.nanoTime();
        return visits.values().stream().map(visit -> {
            long end = visit.stage == Stage.COMPLETE ? visit.since : now;
            return new Dashboard.Row(visit.id, visit.patient, visit.stage,
                    TimeUnit.NANOSECONDS.toSeconds(end - visit.since),
                    TimeUnit.NANOSECONDS.toSeconds(end - visit.arrived), visit.outcome);
        }).toList();
    }

    /** Calculate journey averages from completed visits and sum each patient's limbo time. */
    private synchronized void printReport() {
        System.out.println("\nEvent log");
        events.forEach(System.out::println);

        System.out.println(triageDone && active.isEmpty()
                ? "\nER closed normally" : "\nER closed before all visits could finish");
        System.out.println("Patients seen: " + visits.size());
        System.out.println("Completed visits: " + (visits.size() - active.size()));
        for (Condition.Wing wing : Condition.Wing.values()) {
            List<Visit> wingVisits = visits.values().stream()
                    .filter(visit -> visit.patient.condition().wing == wing).toList();
            var average = wingVisits.stream().filter(visit -> visit.stage == Stage.COMPLETE)
                    .mapToDouble(visit -> (visit.since - visit.arrived) / 1e9).average();
            String mean = average.isPresent() ? "%.2f min".formatted(average.getAsDouble()) : "n/a";
            System.out.printf("%s: %d seen, mean journey %s%n", wing, wingVisits.size(), mean);
        }
        long now = System.nanoTime();
        long incidents = visits.values().stream()
                .filter(visit -> visit.limboNanos > 0 || visit.stage == Stage.LIMBO).count();
        double totalLimbo = visits.values().stream().mapToDouble(visit ->
                (visit.stage == Stage.LIMBO ? now - visit.since : visit.limboNanos) / 1e9).sum();
        System.out.printf("Limbo incidents: %d%nTotal limbo time: %.2f min%n", incidents, totalLimbo);
    }
}
