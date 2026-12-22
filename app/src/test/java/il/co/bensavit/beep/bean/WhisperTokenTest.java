package il.co.bensavit.beep.bean;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class WhisperTokenTest {

    @Test
    public void getColorHex_highConfidence_returnsGreen() {
        WhisperToken token = new WhisperToken("test", 0.99f, 0, 500);
        assertEquals("#4CAF50", token.getColorHex());
    }

    @Test
    public void getColorHex_lowConfidence_returnsRed() {
        WhisperToken token = new WhisperToken("test", 0.10f, 0, 500);
        assertEquals("#E53935", token.getColorHex());
    }

    @Test
    public void getColorHex_mediumConfidence_returnsYellowOrAmber() {
        WhisperToken tokenLevel3 = new WhisperToken("test", 0.82f, 0, 500);
        assertEquals("#FBC02D", tokenLevel3.getColorHex());

        WhisperToken tokenLevel2 = new WhisperToken("test", 0.76f, 0, 500);
        assertEquals("#FFB300", tokenLevel2.getColorHex());
    }

    @Test
    public void getColorHex_boundsCheck_clampsProbability() {
        WhisperToken tokenOver = new WhisperToken("test", 1.5f, 0, 500);
        assertEquals("#4CAF50", tokenOver.getColorHex());

        WhisperToken tokenUnder = new WhisperToken("test", -0.5f, 0, 500);
        assertEquals("#E53935", tokenUnder.getColorHex());
    }
}
