import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Registers patients from a file or from a terminal session. */
public final class Reception {
    public static void main(String[] args) {
        if (args.length > 1) {
            System.err.println("Usage: java Reception [patient-file]");
            System.exit(2);
        }

        try (BufferedReader input = args.length == 0
                    ? new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))
                    : Files.newBufferedReader(Path.of(args[0]));
                Wire triage = Wire.connect(Wire.TRIAGE_PORT)) {
            System.out.println("Reception connected to Triage");
            registerPatients(input, triage);
            triage.request("END");
        } catch (IOException | IllegalArgumentException error) {
            System.err.println("Reception: " + error.getMessage());
            System.exit(1);
        }
    }

    private static void registerPatients(BufferedReader input, Wire triage) throws IOException {
        int lineNumber = 0;
        String line;
        while ((line = input.readLine()) != null) {
            lineNumber++;
            Patient patient;
            try {
                patient = Patient.fromCsv(line);
            } catch (IllegalArgumentException error) {
                System.err.printf("Line %d: %s%n", lineNumber, error.getMessage());
                continue;
            }
            String reply = triage.request(Wire.patientRequest("PATIENT", patient));
            System.out.printf("%s: %s%n", patient.name(), reply.replace('\t', ' '));
        }
    }
}
