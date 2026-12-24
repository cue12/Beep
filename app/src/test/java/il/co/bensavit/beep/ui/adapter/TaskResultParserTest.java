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

    @Test
    public void stripHtml_removesHtmlFontTags() {
        String htmlInput = "<font color=\"#4CAF50\">Hello </font><font color=\"#E53935\">world</font>";
        assertEquals("Hello world", TaskResultParser.stripHtml(htmlInput));
    }

    @Test
    public void getPrimaryText_stripsHtmlTagsFromColoredOutput() {
        String coloredOutput = "<font color=\"#4CAF50\">Confidence </font><font color=\"#FFB300\">test</font>";
        TaskResultParser.ParsedTaskResult result = TaskResultParser.parse(coloredOutput);

        assertEquals("Confidence test", result.getPrimaryText());
    }

    @Test
    public void stripHtml_plainTextComparison_preservesAngleBrackets() {
        String input = "a < b and c > d";
        assertEquals("a < b and c > d", TaskResultParser.stripHtml(input));
    }

    @Test
    public void stripHtml_unescapesHtmlEntities() {
        String input = "&quot;Hello &amp; World&quot; &lt;test&gt;";
        assertEquals("\"Hello & World\" <test>", TaskResultParser.stripHtml(input));
    }

    @Test
    public void stripHtml_preservesNewlinesInMultilineText() {
        String input = "<font color=\"#4CAF50\">First line</font>\nSecond line &amp; &quot;third line&quot;";
        assertEquals("First line\nSecond line & \"third line\"", TaskResultParser.stripHtml(input));
    }

    @Test
    public void stripHtml_entityEncodedHtmlTags_preservesLiteralTags() {
        String input = "&lt;font color=\"#4CAF50\"&gt;Text&lt;/font&gt;";
        assertEquals("<font color=\"#4CAF50\">Text</font>", TaskResultParser.stripHtml(input));
    }

    @Test
    public void stripHtml_multilineHtmlTags_stripsMultilineTags() {
        String input = "<font\n  color=\"#4CAF50\">Text</font>";
        assertEquals("Text", TaskResultParser.stripHtml(input));
    }

    @Test
    public void stripHtml_htmlComments_removesComments() {
        String input = "<!-- HTML comment -->Text<!-- another comment -->";
        assertEquals("Text", TaskResultParser.stripHtml(input));
    }

    @Test
    public void stripHtml_encodedScriptTags_preservesInnerText() {
        String input = "&lt;script&gt;console.log('Hello');&lt;/script&gt;";
        assertEquals("<script>console.log('Hello');</script>", TaskResultParser.stripHtml(input));
    }

    @Test
    public void stripHtml_encodedTagWithAmpersandInAttribute_preservesLiteralAttributes() {
        String input = "&lt;a href=\"http://example.com?a=1&amp;b=2\"&gt;Link Text&lt;/a&gt;";
        assertEquals("<a href=\"http://example.com?a=1&b=2\">Link Text</a>", TaskResultParser.stripHtml(input));
    }

    @Test
    public void stripHtml_preservesBracketedTextLikeIntAndFilename() {
        String input = "In C++, use std::vector<int> and <filename> for dynamic arrays.";
        assertEquals("In C++, use std::vector<int> and <filename> for dynamic arrays.", TaskResultParser.stripHtml(input));
    }

    @Test
    public void stripHtml_closingBreakTags_stripsClosingBreakTags() {
        String input = "Hello<br>world</br>";
        assertEquals("Hello\nworld\n", TaskResultParser.stripHtml(input));
    }

    @Test
    public void stripHtml_textWithGreaterThanSign_preservesTextAccurately() {
        String input = "Result is &lt;font color=\"red\"&gt;active&lt;/font&gt; when count &gt; 5 and val > 2";
        assertEquals("Result is <font color=\"red\">active</font> when count > 5 and val > 2", TaskResultParser.stripHtml(input));
    }

    @Test
    public void stripHtml_encodedTagWithGreaterThanInAttribute_stripsTagWithoutLeakingHtml() {
        String input = "&lt;font data-info=\"val > 5\" color=\"red\"&gt;Sample text&lt;/font&gt;";
        assertEquals("<font data-info=\"val > 5\" color=\"red\">Sample text</font>", TaskResultParser.stripHtml(input));
    }
}
