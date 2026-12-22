package il.co.bensavit.beep.bean;

/**
 * Value object representing an individual transcribed token with probability (confidence) score and timestamps.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Data Model - Read-only value object</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (Value Object instance)</li>
 *   <li><b>Architectural Role:</b> Audio Token Data Model</li>
 *   <li><b>Statefulness:</b> Immutable Data Model</li>
 * </ul>
 */
public class WhisperToken {
    private static final String[] CONFIDENCE_COLORS = {
            "#E53935", // Level 0: Red (p < ~0.58)
            "#F57C00", // Level 1: Deep Orange (~0.58 <= p < ~0.74)
            "#FFB300", // Level 2: Amber (~0.74 <= p < ~0.84)
            "#FBC02D", // Level 3: Yellow (~0.84 <= p < ~0.93)
            "#7CB342", // Level 4: Lime Green (~0.93 <= p < ~0.97)
            "#4CAF50"  // Level 5: Green (p >= ~0.97)
    };

    private final String text;
    private final float probability;
    private final long start;
    private final long end;

    public WhisperToken(String text, float probability, long start, long end) {
        this.text = text != null ? text : "";
        this.probability = Math.max(0.0f, Math.min(1.0f, probability));
        this.start = start;
        this.end = end;
    }

    public String getText() {
        return text;
    }

    public float getProbability() {
        return probability;
    }

    public long getStart() {
        return start;
    }

    public long getEnd() {
        return end;
    }

    /**
     * Calculates the hex color string for this token matching the whisper-cli -pc scale.
     *
     * @return Hex color code string (e.g., "#4CAF50")
     */
    public String getColorHex() {
        double p3 = Math.pow((double) probability, 3);
        int index = (int) (p3 * 6.0);
        if (index < 0) index = 0;
        if (index > 5) index = 5;
        return CONFIDENCE_COLORS[index];
    }

    @Override
    public String toString() {
        return text;
    }
}
