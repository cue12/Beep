package il.co.bensavit.beep;

import org.junit.Test;
import java.io.File;

import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskStatus;

import static org.junit.Assert.*;

public class ExampleUnitTest {

    @Test
    public void addition_isCorrect() {
        assertEquals(4, 2 + 2);
    }

    @Test
    public void taskEntry_snapshotCopy_createsDistinctInstanceWithEqualContents() {
        File file = new File("/path/to/audio.wav");
        TaskEntry original = new TaskEntry(
                file, "key_1", TaskStatus.RUNNING, null, "work_1", 1000L, true, true, "model_a", 5000L
        );

        TaskEntry snapshot = new TaskEntry(original);

        assertNotSame("Snapshot must be a distinct object instance for DiffUtil", original, snapshot);
        assertEquals(original.taskKey, snapshot.taskKey);
        assertEquals(original.status, snapshot.status);
        assertEquals(original.resultText, snapshot.resultText);
        assertEquals(original.file, snapshot.file);
        assertEquals(original.modelName, snapshot.modelName);
        assertEquals(original.elapsedTimeMs, snapshot.elapsedTimeMs);
        assertEquals(original.workId, snapshot.workId);
        assertEquals(original.isSummaryExpanded, snapshot.isSummaryExpanded);
        assertEquals(original.isTranscriptionExpanded, snapshot.isTranscriptionExpanded);
        assertEquals(original.timestamp, snapshot.timestamp);
    }

    @Test
    public void htmlTagPattern_detectsRealHtmlTagsAndIgnoresMathComparisons() {
        java.util.regex.Pattern htmlTagPattern = java.util.regex.Pattern.compile("<[a-zA-Z/][^>]*>");

        assertTrue("Should detect standard paragraph tag", htmlTagPattern.matcher("<p>Hello</p>").find());
        assertTrue("Should detect line break tag", htmlTagPattern.matcher("Line 1<br/>Line 2").find());
        assertTrue("Should detect bold tag", htmlTagPattern.matcher("<b>Bold Text</b>").find());

        assertFalse("Should ignore math comparison 5 < 10 and 20 > 15", htmlTagPattern.matcher("5 < 10 and 20 > 15").find());
        assertFalse("Should ignore raw text with single angle bracket x < y", htmlTagPattern.matcher("x < y").find());
    }
}
