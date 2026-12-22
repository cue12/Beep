package il.co.bensavit.beep.services;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import il.co.bensavit.beep.bean.WhisperSegment;
import il.co.bensavit.beep.bean.WhisperToken;

import static org.junit.Assert.assertEquals;

public class TranscriptionResultFormatterTest {

  @Test
  public void formatSegments_nullList_returnsEmptyString() {
    assertEquals("", TranscriptionResultFormatter.formatSegments(null));
  }

  @Test
  public void formatSegments_emptyList_returnsEmptyString() {
    assertEquals("", TranscriptionResultFormatter.formatSegments(Collections.emptyList()));
  }

  @Test
  public void formatSegments_singleSegment_returnsSentence() {
    List<WhisperSegment> list = Collections.singletonList(
        new WhisperSegment(0, 1000, "Hello world.")
    );
    assertEquals("Hello world.", TranscriptionResultFormatter.formatSegments(list));
  }

  @Test
  public void formatSegments_multipleSegments_concatenatesSentences() {
    List<WhisperSegment> list = new ArrayList<>();
    list.add(new WhisperSegment(0, 1000, "Hello. "));
    list.add(new WhisperSegment(1000, 2000, "This is a test."));

    assertEquals("Hello. This is a test.", TranscriptionResultFormatter.formatSegments(list));
  }

  @Test
  public void formatSegments_listWithNullElements_skipsNullsSafely() {
    List<WhisperSegment> list = new ArrayList<>();
    list.add(new WhisperSegment(0, 500, "Start "));
    list.add(null);
    list.add(new WhisperSegment(500, 1000, "End"));

    assertEquals("Start End", TranscriptionResultFormatter.formatSegments(list));
  }

  @Test
  public void formatColoredTokens_nullOrEmpty_returnsEmptyString() {
    assertEquals("", TranscriptionResultFormatter.formatColoredTokens(null));
    assertEquals("", TranscriptionResultFormatter.formatColoredTokens(Collections.emptyList()));
  }

  @Test
  public void formatColoredTokens_mergesContiguousTokensWithSameColor() {
    List<WhisperToken> tokens = new ArrayList<>();
    tokens.add(new WhisperToken("Hello ", 0.99f, 0, 500)); // #4CAF50
    tokens.add(new WhisperToken("world. ", 0.98f, 500, 1000)); // #4CAF50
    tokens.add(new WhisperToken("Warning!", 0.10f, 1000, 1500)); // #E53935

    String html = TranscriptionResultFormatter.formatColoredTokens(tokens);
    assertEquals("<font color=\"#4CAF50\">Hello world. </font><font color=\"#E53935\">Warning!</font>", html);
  }

  @Test
  public void formatColoredTokens_escapesHtmlSpecialCharactersAndHandlesUtf8() {
    List<WhisperToken> tokens = new ArrayList<>();
    tokens.add(new WhisperToken("<שלום>", 0.99f, 0, 500)); // #4CAF50
    tokens.add(new WhisperToken(" עולם & ארץ", 0.94f, 500, 1000)); // #7CB342

    String html = TranscriptionResultFormatter.formatColoredTokens(tokens);
    assertEquals("<font color=\"#4CAF50\">&lt;שלום&gt;</font><font color=\"#7CB342\"> עולם &amp; ארץ</font>", html);
  }

  @Test
  public void formatColoredTokens_handlesSurrogatePairsWithoutSplitting() {
    List<WhisperToken> tokens = new ArrayList<>();
    tokens.add(new WhisperToken("Emoji: 😀 ", 0.99f, 0, 500));
    tokens.add(new WhisperToken("🎉 party!", 0.10f, 500, 1000));

    String html = TranscriptionResultFormatter.formatColoredTokens(tokens);
    assertEquals("<font color=\"#4CAF50\">Emoji: 😀 </font><font color=\"#E53935\">🎉 party!</font>", html);
  }

  @Test
  public void formatColoredSegments_nullList_returnsEmptyString() {
    assertEquals("", TranscriptionResultFormatter.formatColoredSegments(null));
  }

  @Test
  public void formatColoredSegments_emptyList_returnsEmptyString() {
    assertEquals("", TranscriptionResultFormatter.formatColoredSegments(Collections.emptyList()));
  }

  @Test
  public void formatColoredSegments_withTokenLists_concatenatesFormattedHtml() {
    List<WhisperToken> tokens1 = Collections.singletonList(new WhisperToken("Hello. ", 0.99f, 0, 500));
    List<WhisperToken> tokens2 = Collections.singletonList(new WhisperToken("World.", 0.10f, 500, 1000));

    List<WhisperSegment> list = new ArrayList<>();
    list.add(new WhisperSegment(0, 1000, "Hello. ", tokens1));
    list.add(new WhisperSegment(1000, 2000, "World.", tokens2));

    assertEquals("<font color=\"#4CAF50\">Hello. </font><font color=\"#E53935\">World.</font>",
        TranscriptionResultFormatter.formatColoredSegments(list));
  }

  @Test
  public void formatColoredSegments_withColoredSentencesFallback_concatenatesHtml() {
    List<WhisperSegment> list = new ArrayList<>();
    list.add(new WhisperSegment(0, 1000, "Hello. ", "<font color=\"#4CAF50\">Hello. </font>"));
    list.add(new WhisperSegment(1000, 2000, "World.", "<font color=\"#E53935\">World.</font>"));

    assertEquals("<font color=\"#4CAF50\">Hello. </font><font color=\"#E53935\">World.</font>",
        TranscriptionResultFormatter.formatColoredSegments(list));
  }

  @Test
  public void formatColoredSegments_withMultiByteUtf8AndEscapes_concatenatesHtmlSafely() {
    List<WhisperSegment> list = new ArrayList<>();
    list.add(new WhisperSegment(0, 1000, "שלום", "<font color=\"#4CAF50\">&lt;שלום&gt;</font>"));
    list.add(null);
    list.add(new WhisperSegment(1000, 2000, "עולם", "<font color=\"#7CB342\">עולם &amp; ארץ</font>"));

    assertEquals("<font color=\"#4CAF50\">&lt;שלום&gt;</font><font color=\"#7CB342\">עולם &amp; ארץ</font>",
        TranscriptionResultFormatter.formatColoredSegments(list));
  }
}
