import java.util.List;

/** Formats one immutable snapshot as a terminal table. */
final class Dashboard {
    /** Copy the values needed for a refresh so rendering can proceed while ER state changes. */
    record Row(long id, Patient patient, ER.Stage stage, long stageTime, long journeyTime,
            Condition.Outcome outcome) {}

    private static final String[] HEADERS = {
        "Patient details", "Awaiting Triage", "Being Triaged", "In Limbo",
        "Being Investigated", "Final Outcome"
    };
    private static final int[] MIN_WIDTHS = { 35, 15, 13, 18, 19, 20 };

    private final boolean interactive = System.console() != null
            && System.getenv("TERM") != null && !"dumb".equals(System.getenv("TERM"));

    void render(List<Row> snapshot, boolean last) {
        List<String[]> rows = snapshot.stream().map(Dashboard::cells).toList();
        int[] widths = MIN_WIDTHS.clone();
        for (String[] row : rows) {
            for (int column = 0; column < widths.length; column++) {
                widths[column] = Math.max(widths[column], row[column].length());
            }
        }

        StringBuilder table = new StringBuilder();
        if (interactive) {
            table.append("\033[H\033[2J");
        }
        table.append(last ? "Virtual ER | Final dashboard\n" : "Virtual ER | Live dashboard\n");
        table.append("Time in simulated minutes [stage/total]\n");
        appendRule(table, widths);
        appendRow(table, HEADERS, widths);
        appendRule(table, widths);
        for (String[] row : rows) {
            appendRow(table, row, widths);
        }
        appendRule(table, widths);
        System.out.print(table);
        System.out.flush();
    }

    /** Keep patient details visible and fill only the column for the current stage. */
    private static String[] cells(Row row) {
        Patient patient = row.patient();
        String details = "#%d %s | %s | %s".formatted(row.id(), patient.name(), patient.birthDate(),
                patient.condition().label);
        String[] cells = { details, "", "", "", "", "" };
        String time = "[%d/%d]".formatted(row.stageTime(), row.journeyTime());
        String wingAndTime = patient.condition().wing + " " + time;
        switch (row.stage()) {
            case AWAITING_TRIAGE -> cells[1] = time;
            case TRIAGING -> cells[2] = time;
            case LIMBO -> cells[3] = wingAndTime;
            case INVESTIGATING -> cells[4] = wingAndTime;
            case COMPLETE -> cells[5] = "%s (%d min)".formatted(row.outcome().label, row.journeyTime());
        }
        return cells;
    }

    private static void appendRule(StringBuilder table, int[] widths) {
        for (int width : widths) {
            table.append('+').append("-".repeat(width + 2));
        }
        table.append("+\n");
    }

    private static void appendRow(StringBuilder table, String[] cells, int[] widths) {
        for (int column = 0; column < widths.length; column++) {
            String cell = cells[column];
            table.append("| ").append(cell).append(" ".repeat(widths[column] - cell.length() + 1));
        }
        table.append("|\n");
    }
}
