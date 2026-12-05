package il.co.bensavit.beep.services;

import il.co.bensavit.beep.bean.WhisperSegment;

import java.util.List;

/**
 * Pure functional component for formatting transcription segments into final output strings.
 * Zero side effects, stateless, and 100% unit-testable.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Functional - Pure static helper functions</li>
 *   <li><b>Singleton / Scope:</b> N/A (Utility Class)</li>
 *   <li><b>Architectural Role:</b> Domain Service / Text Formatting Utility</li>
 *   <li><b>Statefulness:</b> Stateless</li>
 * </ul>
 */
public final class TranscriptionResultFormatter {

  private TranscriptionResultFormatter() {
    // Utility class; prevent instantiation
  }

  /**
   * Concatenates a list of Whisper transcription segments into a single cohesive transcript string.
   *
   * @param segments list of transcribed segments (may be null or empty)
   * @return concatenated sentence string, or empty string if input is null or empty
   */
  public static String formatSegments(List<WhisperSegment> segments) {
    if (segments == null || segments.isEmpty()) {
      return "";
    }
    StringBuilder sb = new StringBuilder();
    for (WhisperSegment segment : segments) {
      if (segment != null && segment.getSentence() != null) {
        sb.append(segment.getSentence());
      }
    }
    return sb.toString();
  }
}
