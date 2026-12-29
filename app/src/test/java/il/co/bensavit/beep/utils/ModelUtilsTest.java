package il.co.bensavit.beep.utils;

import android.app.Application;
import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import il.co.bensavit.beep.R;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class ModelUtilsTest {

    @Test
    public void formatModelDisplayName_stripsModelSelectedPrefixAndAttemptSuffix() {
        Context context = RuntimeEnvironment.getApplication();

        assertEquals(
                "Gemini 2.5 Flash Lite",
                ModelUtils.formatModelDisplayName(context, "MODEL_SELECTED:gemini-2.5-flash-lite|2/3"));
        assertEquals(
                "Gemini 2.5 Flash",
                ModelUtils.formatModelDisplayName(context, "MODEL_SELECTED:gemini-2.5-flash"));
        assertEquals(
                context.getString(R.string.gemini_auto),
                ModelUtils.formatModelDisplayName(context, "MODEL_SELECTED:auto|2/3"));
        assertEquals(
                "",
                ModelUtils.formatModelDisplayName(context, "MODEL_SELECTED:|2/3"));
        assertEquals(
                "Gemini 2.5 Flash",
                ModelUtils.formatModelDisplayName(context, "  MODEL_SELECTED:gemini-2.5-flash|2/3  "));
        assertEquals(
                "",
                ModelUtils.formatModelDisplayName(context, "  MODEL_SELECTED:|2/3  "));
        assertEquals(
                context.getString(R.string.gemini_auto),
                ModelUtils.formatModelDisplayName(context, "AUTO"));
        assertEquals(
                context.getString(R.string.gemini_auto),
                ModelUtils.formatModelDisplayName(context, "  Auto  "));
        assertEquals(
                context.getString(R.string.gemini_auto),
                ModelUtils.formatModelDisplayName(context, "MODEL_SELECTED:AUTO|2/3"));
    }
}
