package il.co.bensavit.beep.bean;

/**
 * Value object representing a single transcribed audio segment timestamped with start/end millisecond offsets.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Data Model - Read-only value object</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (Value Object instance)</li>
 *   <li><b>Architectural Role:</b> Audio Segment Data Model</li>
 *   <li><b>Statefulness:</b> Immutable Data Model</li>
 * </ul>
 */
public class WhisperSegment {
  private final long start;
  private final long end;
  private final String sentence;

  public WhisperSegment(long start, long end, String sentence) {
    this.start = start;
    this.end = end;
    this.sentence = sentence;
  }

  public long getStart() {
    return start;
  }

  public long getEnd() {
    return end;
  }

  public String getSentence() {
    return sentence;
  }

  @Override
  public String toString() {
    return sentence;
  }
}
