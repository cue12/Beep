package il.co.bensavit.beep.services;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import il.co.bensavit.beep.bean.WhisperSegment;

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
}
