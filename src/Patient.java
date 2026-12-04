import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Validated intake details shared by both arrival routes. */
record Patient(String name, LocalDate birthDate, Condition condition) {
    private static final String FIELD = "\"((?:[^\"]|\"\")*)\"";
    private static final Pattern ROW = Pattern.compile(
            "\\s*" + FIELD + "\\s*,\\s*" + FIELD + "\\s*,\\s*" + FIELD + "\\s*");

    /** Identify a person across arrival routes independently of the ID assigned to each visit. */
    record Identity(String name, LocalDate birthDate) {}

    Identity identity() {
        return new Identity(name, birthDate);
    }

    static Patient parse(String name, String birthDate, String complaint) {
        String cleanName = name.strip();
        if (cleanName.isEmpty() || cleanName.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Enter a nonempty name without control characters");
        }
        if (!birthDate.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            throw new IllegalArgumentException("Date of birth must use yyyy-mm-dd");
        }
        try {
            return new Patient(cleanName, LocalDate.parse(birthDate), Condition.parse(complaint));
        } catch (DateTimeParseException error) {
            throw new IllegalArgumentException("Invalid date of birth: " + birthDate);
        }
    }

    /** Read the three quoted fields, including escaped quotes inside a field. */
    static Patient fromCsv(String line) {
        Matcher match = ROW.matcher(line);
        if (!match.matches()) {
            throw new IllegalArgumentException("Expected three quoted CSV fields");
        }
        return parse(unquote(match.group(1)), unquote(match.group(2)), unquote(match.group(3)));
    }

    private static String unquote(String value) {
        return value.replace("\"\"", "\"");
    }
}
