import java.util.random.RandomGenerator;

/** The investigation and outcome profile for each complaint. */
enum Condition {
    CHEST_PAIN("Chest Pain", Wing.MAJORS, 60, 180, 70, 10),
    HEAD_INJURY("Head Injury", Wing.MAJORS, 60, 60, 0, 100),
    ANKLE_SPRAIN("Ankle Sprain", Wing.MINORS, 120, 240, 80, 0),
    FEVER("Fever", Wing.MINORS, 60, 60, 90, 10);

    enum Wing { MAJORS, MINORS }

    enum Outcome {
        DISCHARGED("Discharged"), OBSERVATION("Observation"), ADMITTED("Admitted");

        final String label;

        Outcome(String label) {
            this.label = label;
        }
    }

    final String label;
    final Wing wing;
    private final int minimum;
    private final int maximum;
    private final int discharge;
    private final int observation;

    Condition(String label, Wing wing, int minimum, int maximum, int discharge, int observation) {
        this.label = label;
        this.wing = wing;
        this.minimum = minimum;
        this.maximum = maximum;
        this.discharge = discharge;
        this.observation = observation;
    }

    static Condition parse(String label) {
        for (Condition condition : values()) {
            if (condition.label.equalsIgnoreCase(label.strip())) {
                return condition;
            }
        }
        throw new IllegalArgumentException("Unknown condition: " + label);
    }

    /** Use the exact duration when both bounds agree, or sample with both endpoints included. */
    int seconds(RandomGenerator random) {
        return minimum == maximum ? minimum : random.nextInt(minimum, maximum + 1);
    }

    /** Compare one draw against the cumulative cutoffs. Any remaining share is admission. */
    Outcome outcome(RandomGenerator random) {
        int draw = random.nextInt(100);
        if (draw < discharge) {
            return Outcome.DISCHARGED;
        }
        if (draw < discharge + observation) {
            return Outcome.OBSERVATION;
        }
        return Outcome.ADMITTED;
    }
}
