package il.co.bensavit.beep.ui.adapter;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TaskResultParserTest {

    @Test
    public void parse_descriptionJsonPayload_extractsDescriptionSection() {
        String json = "{\n  \"Description\": \"A vibrant sunset over mountain peaks.\"\n}";
        TaskResultParser.ParsedTaskResult result = TaskResultParser.parse(json);

        assertTrue(result.isStructured);
        assertTrue(result.hasDescription());
        assertFalse(result.hasSummary());
        assertFalse(result.hasTranscription());
        assertEquals("A vibrant sunset over mountain peaks.", result.descriptionText);
        assertEquals("A vibrant sunset over mountain peaks.", result.getPrimaryText());
    }

    @Test
    public void parse_summaryJsonPayload_extractsSummarySection() {
        String json = "{\n  \"Summary\": \"This text discusses software architecture.\"\n}";
        TaskResultParser.ParsedTaskResult result = TaskResultParser.parse(json);

        assertTrue(result.isStructured);
        assertTrue(result.hasSummary());
        assertFalse(result.hasDescription());
        assertFalse(result.hasTranscription());
        assertEquals("This text discusses software architecture.", result.summaryText);
        assertEquals("This text discusses software architecture.", result.getPrimaryText());
    }

    @Test
    public void parse_transcriptionAndSummaryPayload_prefersTranscriptionForPrimaryText_andCombinesAllText() {
        String json = "{\n  \"Transcription\": \"Full audio speech content\",\n  \"Summary\": \"Short recap\"\n}";
        TaskResultParser.ParsedTaskResult result = TaskResultParser.parse(json);

        assertTrue(result.isStructured);
        assertTrue(result.hasTranscription());
        assertTrue(result.hasSummary());
        assertEquals("Full audio speech content", result.transcriptionText);
        assertEquals("Short recap", result.summaryText);
        assertEquals("Full audio speech content", result.getPrimaryText());
        assertEquals("Short recap\n\nFull audio speech content", result.getAllText());
    }

    @Test
    public void parse_plainText_returnsUnstructuredResult() {
        String plain = "Raw text result without JSON formatting.";
        TaskResultParser.ParsedTaskResult result = TaskResultParser.parse(plain);

        assertFalse(result.isStructured);
        assertFalse(result.hasDescription());
        assertFalse(result.hasSummary());
        assertFalse(result.hasTranscription());
        assertEquals(plain, result.getPrimaryText());
        assertEquals(plain, result.getAllText());
    }
}
