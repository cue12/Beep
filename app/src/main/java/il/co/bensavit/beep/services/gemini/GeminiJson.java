package il.co.bensavit.beep.services.gemini;

import org.json.JSONObject;

final class GeminiJson {

  private GeminiJson() {}

  static String optNonNullString(JSONObject obj, String key) {
    Object value = obj.opt(key);
    return value instanceof String ? (String) value : "";
  }
}
