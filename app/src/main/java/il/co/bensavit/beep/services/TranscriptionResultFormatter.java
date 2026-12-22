package il.co.bensavit.beep.services;

import il.co.bensavit.beep.bean.WhisperSegment;
import il.co.bensavit.beep.bean.WhisperToken;

import java.util.List;

/**
 * Pure functional component for formatting transcription segments into final output strings,
 * supporting both plain text and confidence-colored HTML output.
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

  /**
   * Formats a list of Whisper tokens into a confidence-colored HTML string.
   * Contiguous tokens with the same confidence color are merged into single `<font color="...">` tags,
   * and special HTML characters (`&`, `<`, `>`) are safely escaped.
   *
   * @param tokens list of transcribed tokens (may be null or empty)
   * @return confidence-colored HTML string, or empty string if input is null or empty
   */
  public static String formatColoredTokens(List<WhisperToken> tokens) {
    if (tokens == null || tokens.isEmpty()) {
      return "";
    }
    StringBuilder sb = new StringBuilder();
    boolean fontOpen = false;
    String currentColor = null;

    for (WhisperToken token : tokens) {
      if (token == null) {
        continue;
      }
      String text = token.getText();
      if (text == null || text.isEmpty()) {
        continue;
      }
      String tokenColor = token.getColorHex();

      if (!fontOpen || currentColor == null || !currentColor.equals(tokenColor)) {
        if (fontOpen) {
          sb.append("</font>");
        }
        sb.append("<font color=\"").append(tokenColor).append("\">");
        fontOpen = true;
        currentColor = tokenColor;
      }

      for (int i = 0; i < text.length(); i++) {
        char c = text.charAt(i);
        if (Character.isHighSurrogate(c) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) {
          sb.append(c).append(text.charAt(++i));
        } else if (c == '&') {
          sb.append("&amp;");
        } else if (c == '<') {
          sb.append("&lt;");
        } else if (c == '>') {
          sb.append("&gt;");
        } else {
          sb.append(c);
        }
      }
    }
    if (fontOpen) {
      sb.append("</font>");
    }
    return sb.toString();
  }

  /**
   * Concatenates a list of Whisper transcription segments into a confidence-colored HTML transcript string.
   *
   * @param segments list of transcribed segments (may be null or empty)
   * @return concatenated confidence-colored HTML string, or empty string if input is null or empty
   */
  public static String formatColoredSegments(List<WhisperSegment> segments) {
    if (segments == null || segments.isEmpty()) {
      return "";
    }
    StringBuilder sb = new StringBuilder();
    for (WhisperSegment segment : segments) {
      if (segment == null) {
        continue;
      }
      if (segment.getTokens() != null && !segment.getTokens().isEmpty()) {
        sb.append(formatColoredTokens(segment.getTokens()));
      } else if (segment.getColoredSentence() != null) {
        sb.append(segment.getColoredSentence());
      } else if (segment.getSentence() != null) {
        sb.append(segment.getSentence());
      }
    }
    return sb.toString();
  }
}
