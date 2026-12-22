package il.co.bensavit.beep.bean;

import java.util.Collections;
import java.util.List;

/**
 * Value object representing a single transcribed audio segment timestamped with start/end millisecond offsets
 * and confidence-colored text formatting.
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
  private final String coloredSentence;
  private final List<WhisperToken> tokens;

  public WhisperSegment(long start, long end, String sentence) {
    this(start, end, sentence, Collections.emptyList());
  }

  public WhisperSegment(long start, long end, String sentence, List<WhisperToken> tokens) {
    this(start, end, sentence, null, tokens);
  }

  public WhisperSegment(long start, long end, String sentence, String coloredSentence) {
    this(start, end, sentence, coloredSentence, Collections.emptyList());
  }

  public WhisperSegment(long start, long end, String sentence, String coloredSentence, List<WhisperToken> tokens) {
    this.start = start;
    this.end = end;
    this.sentence = sentence;
    this.coloredSentence = coloredSentence;
    this.tokens = tokens != null ? Collections.unmodifiableList(tokens) : Collections.emptyList();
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

  public String getColoredSentence() {
    if (coloredSentence != null) {
      return coloredSentence;
    }
    if (tokens != null && !tokens.isEmpty()) {
      return il.co.bensavit.beep.services.TranscriptionResultFormatter.formatColoredTokens(tokens);
    }
    return sentence;
  }

  public List<WhisperToken> getTokens() {
    return tokens;
  }

  @Override
  public String toString() {
    return sentence;
  }
}
