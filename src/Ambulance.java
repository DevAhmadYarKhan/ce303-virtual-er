import java.io.IOException;

/** Sends one pretriaged patient directly to ER. */
public final class Ambulance {
    public static void main(String[] args) {
        // Check the arguments before connecting so invalid bookings work without a running ER.
        Patient patient;
        try {
            if (args.length != 3) {
                throw new IllegalArgumentException("Expected a name, date of birth and condition");
            }
            patient = Patient.parse(args[0], args[1], args[2]);
        } catch (IllegalArgumentException error) {
            System.err.println("Ambulance: " + error.getMessage());
            System.err.println("Usage: java Ambulance \"Full Name\" yyyy-mm-dd \"Condition\"");
            System.exit(2);
            return;
        }
        // Each ambulance process sends one booking and closes its connection after the reply.
        try (Wire er = Wire.connect(Wire.ER_PORT)) {
            String reply = er.request(Wire.patientRequest("AMBULANCE", patient));
            System.out.printf("%s: %s%n", patient.name(), reply.replace('\t', ' '));
        } catch (IOException error) {
            System.err.println("Ambulance could not contact ER: " + error.getMessage());
            System.exit(1);
        }
    }
}
