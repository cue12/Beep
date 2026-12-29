package il.co.bensavit.beep.utils;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TaskProgressProtocolTest {

    @Test
    public void isFetchingModelsPayload_handlesTokenPrefixWhitespaceAndNonMatchingInputs() {
        assertFalse(TaskProgressProtocol.isFetchingModelsPayload(null));
        assertTrue(TaskProgressProtocol.isFetchingModelsPayload(TaskProgressProtocol.FETCHING_MODELS_TOKEN));
        assertTrue(TaskProgressProtocol.isFetchingModelsPayload(" " + TaskProgressProtocol.FETCHING_MODELS_TOKEN + " "));
        assertTrue(TaskProgressProtocol.isFetchingModelsPayload(TaskProgressProtocol.FETCHING_MODELS_PREFIX));
        assertTrue(TaskProgressProtocol.isFetchingModelsPayload(TaskProgressProtocol.FETCHING_MODELS_PREFIX + "   "));
        assertTrue(TaskProgressProtocol.isFetchingModelsPayload(TaskProgressProtocol.FETCHING_MODELS_PREFIX + "Fetching..."));
        assertTrue(TaskProgressProtocol.isFetchingModelsPayload("  " + TaskProgressProtocol.FETCHING_MODELS_PREFIX + "Fetching...  "));
        assertFalse(TaskProgressProtocol.isFetchingModelsPayload("FETCHING_MODELS_OTHER"));
        assertFalse(TaskProgressProtocol.isFetchingModelsPayload("Plain progress"));
    }

    @Test
    public void isModelSelectedPayload_handlesWhitespacePaddedAndNonMatchingInputs() {
        assertFalse(TaskProgressProtocol.isModelSelectedPayload(null));
        assertFalse(TaskProgressProtocol.isModelSelectedPayload("   "));
        assertFalse(TaskProgressProtocol.isModelSelectedPayload("gemini-2.5-flash"));
        assertTrue(TaskProgressProtocol.isModelSelectedPayload("MODEL_SELECTED:gemini-2.5-flash"));
        assertTrue(TaskProgressProtocol.isModelSelectedPayload("  MODEL_SELECTED:gemini-2.5-flash|2/3  "));
        assertTrue(TaskProgressProtocol.isModelSelectedPayload(" MODEL_SELECTED:|2/3 "));
    }

    @Test
    public void extractSelectedModelId_handlesPrefixedAttemptWhitespaceMalformedAndPlainIds() {
        assertNull(TaskProgressProtocol.extractSelectedModelId(null));
        assertNull(TaskProgressProtocol.extractSelectedModelId("gemini-2.5-flash"));
        assertEquals(
                "gemini-2.5-flash",
                TaskProgressProtocol.extractSelectedModelId("MODEL_SELECTED:gemini-2.5-flash"));
        assertEquals(
                "gemini-2.5-flash",
                TaskProgressProtocol.extractSelectedModelId("  MODEL_SELECTED:gemini-2.5-flash  "));
        assertEquals(
                "gemini-2.5-flash",
                TaskProgressProtocol.extractSelectedModelId("MODEL_SELECTED:  gemini-2.5-flash  "));
        assertEquals(
                "gemini-2.5-flash-lite",
                TaskProgressProtocol.extractSelectedModelId("MODEL_SELECTED:gemini-2.5-flash-lite|2/3"));
        assertEquals(
                "gemini-2.5-flash-lite",
                TaskProgressProtocol.extractSelectedModelId("  MODEL_SELECTED:gemini-2.5-flash-lite|2/3  "));
        assertNull(TaskProgressProtocol.extractSelectedModelId("MODEL_SELECTED:|2/3"));
        assertNull(TaskProgressProtocol.extractSelectedModelId(" MODEL_SELECTED:|2/3 "));
        assertNull(TaskProgressProtocol.extractSelectedModelId("MODEL_SELECTED:   "));
        assertNull(TaskProgressProtocol.extractSelectedModelId("MODEL_SELECTED:"));
    }

    @Test
    public void extractDisplayMessage_stripsProtocolPrefixesAndNormalizesEmptyPayloadsToNull() {
        assertNull(TaskProgressProtocol.extractDisplayMessage(null));
        assertNull(TaskProgressProtocol.extractDisplayMessage(""));
        assertNull(TaskProgressProtocol.extractDisplayMessage("   "));
        assertEquals("Plain progress", TaskProgressProtocol.extractDisplayMessage("Plain progress"));
        assertEquals("Plain progress", TaskProgressProtocol.extractDisplayMessage("  Plain progress  "));

        assertEquals(
                "MODEL_SELECTED:gemini-2.5-flash-lite",
                TaskProgressProtocol.extractDisplayMessage("MODEL_SELECTED:gemini-2.5-flash-lite|2/4"));
        assertEquals(
                "MODEL_SELECTED:gemini-2.5-flash-lite",
                TaskProgressProtocol.extractDisplayMessage("  MODEL_SELECTED:gemini-2.5-flash-lite|2/4  "));
        assertEquals(
                "MODEL_SELECTED:gemini-2.5-flash",
                TaskProgressProtocol.extractDisplayMessage("MODEL_SELECTED:gemini-2.5-flash"));
        assertNull(TaskProgressProtocol.extractDisplayMessage("MODEL_SELECTED:"));
        assertNull(TaskProgressProtocol.extractDisplayMessage("MODEL_SELECTED:|2/3"));

        assertNull(TaskProgressProtocol.extractDisplayMessage(TaskProgressProtocol.FETCHING_MODELS_TOKEN));
        assertNull(TaskProgressProtocol.extractDisplayMessage(" " + TaskProgressProtocol.FETCHING_MODELS_TOKEN + " "));
        assertNull(TaskProgressProtocol.extractDisplayMessage(TaskProgressProtocol.FETCHING_MODELS_PREFIX));
        assertNull(TaskProgressProtocol.extractDisplayMessage(TaskProgressProtocol.FETCHING_MODELS_PREFIX + "   "));
        assertEquals(
                "Fetching...",
                TaskProgressProtocol.extractDisplayMessage(TaskProgressProtocol.FETCHING_MODELS_PREFIX + "Fetching..."));
        assertEquals(
                "Fetching...",
                TaskProgressProtocol.extractDisplayMessage("  " + TaskProgressProtocol.FETCHING_MODELS_PREFIX + "Fetching...  "));

        assertEquals(
                "Retrying...",
                TaskProgressProtocol.extractDisplayMessage("GEMINI_STAGE:2/4|Retrying..."));
        assertEquals(
                "Retrying...",
                TaskProgressProtocol.extractDisplayMessage("  GEMINI_STAGE:2/4|Retrying...  "));
        assertEquals(
                "Retrying...",
                TaskProgressProtocol.extractDisplayMessage("GEMINI_STAGE:Retrying..."));
        assertNull(TaskProgressProtocol.extractDisplayMessage("GEMINI_STAGE:2/4|   "));
        assertNull(TaskProgressProtocol.extractDisplayMessage("GEMINI_STAGE:   "));
    }
}
