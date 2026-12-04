import java.io.EOFException;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Forwards registrations to ER and runs the three nurses on a shared work queue. */
public final class Triage {
    public static void main(String[] args) {
        try (ServerSocket listener = Wire.listen(Wire.TRIAGE_PORT);
                Wire er = Wire.connect(Wire.ER_PORT)) {
            er.request("TRIAGE");
            System.out.println("Triage listening on port " + Wire.TRIAGE_PORT);
            try (Socket socket = listener.accept(); Wire reception = new Wire(socket)) {
                runShift(reception, er);
            }
        } catch (IOException error) {
            System.err.println("Triage: " + error.getMessage());
            System.exit(1);
        }
    }

    /** Keep the intake connection open until queued assessments and handoffs finish. */
    private static void runShift(Wire reception, Wire er) throws IOException {
        AtomicReference<IOException> failure = new AtomicReference<>();
        try (ExecutorService nurses = Executors.newFixedThreadPool(3)) {
            try {
                receivePatients(reception, er, nurses, failure);
            } catch (IOException error) {
                nurses.shutdownNow();
                throw error;
            }
        }

        // Closing the pool waits for its queue to drain before ER gets the final signal.
        if (failure.get() != null) {
            throw failure.get();
        }
        er.request("DONE");
        reception.send("OK");
    }

    private static void receivePatients(Wire reception, Wire er, ExecutorService nurses,
            AtomicReference<IOException> failure) throws IOException {
        String[] request;
        while ((request = reception.receive()) != null) {
            if (request.length == 1 && request[0].equals("END")) {
                return;
            }

            Patient patient;
            try {
                if (!request[0].equals("PATIENT")) {
                    throw new IllegalArgumentException("Expected a PATIENT or END request");
                }
                patient = Wire.patient(request);
            } catch (IllegalArgumentException error) {
                reception.send("ERROR\t" + error.getMessage().replaceAll("\\p{Cntrl}", " "));
                continue;
            }

            // Register first so ER can display the patient while they wait for a nurse.
            String reply = er.request(Wire.patientRequest("REGISTER", patient));
            if (reply.startsWith("ACCEPTED\t")) {
                long id = Long.parseLong(reply.substring(9));
                nurses.submit(() -> seePatient(id, er, reception, failure));
            }
            reception.send(reply);
        }
        throw new EOFException("Reception disconnected before sending END");
    }

    private static void seePatient(long id, Wire er, Wire reception,
            AtomicReference<IOException> failure) {
        if (failure.get() != null) {
            return;
        }
        try {
            er.request("START\t" + id);
            int duration = ThreadLocalRandom.current().nextInt(5, 16);
            // The request has returned and released the socket lock, so other nurses can use it.
            TimeUnit.SECONDS.sleep(duration);
            er.request("HANDOFF\t" + id);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } catch (IOException error) {
            if (failure.compareAndSet(null, error)) {
                // Wake the intake loop if it is blocked waiting for more input.
                try {
                    reception.close();
                } catch (IOException closeError) {
                    error.addSuppressed(closeError);
                }
            }
        }
    }
}
