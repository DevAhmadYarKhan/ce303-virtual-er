import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Registers patients from a file or from a terminal session. */
public final class Reception {
    public static void main(String[] args) {
        if (args.length > 1) {
            System.err.println("Too many arguments. Enter at most one patient filename.");
            System.exit(2);
        }

        try {
            // Take a snapshot before connecting so a file read error cannot leave a partial intake.
            List<String> fileRows = args.length == 1
                    ? Files.readAllLines(Path.of(args[0]), StandardCharsets.UTF_8) : null;
            try (Wire triage = Wire.connect(Wire.TRIAGE_PORT)) {
                System.out.println("Reception connected to Triage");
                // Register terminal input as it arrives, since the user may leave the stream open.
                if (fileRows == null) {
                    try (BufferedReader input = new BufferedReader(
                            new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
                        int lineNumber = 0;
                        String line;
                        while ((line = input.readLine()) != null) {
                            registerPatient(line, ++lineNumber, triage);
                        }
                    }
                } else {
                    for (int index = 0; index < fileRows.size(); index++) {
                        registerPatient(fileRows.get(index), index + 1, triage);
                    }
                }
                triage.request("END");
            }
        } catch (IOException | IllegalArgumentException error) {
            System.err.println("Reception: " + error.getMessage());
            System.exit(1);
        }
    }

    /** Report a malformed record by line number and let intake continue with the next one. */
    private static void registerPatient(String line, int lineNumber, Wire triage) throws IOException {
        Patient patient;
        try {
            patient = Patient.fromCsv(line);
        } catch (IllegalArgumentException error) {
            System.err.printf("Line %d: %s%n", lineNumber, error.getMessage());
            return;
        }
        String reply = triage.request(Wire.patientRequest("PATIENT", patient));
        System.out.printf("%s: %s%n", patient.name(), reply.replace('\t', ' '));
    }
}
