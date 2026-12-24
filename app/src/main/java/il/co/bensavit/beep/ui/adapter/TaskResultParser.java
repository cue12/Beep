package il.co.bensavit.beep.ui.adapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.jsoup.parser.Parser;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Pure functional parser extracting structured {@code Summary} and {@code Transcription}
 * sections from raw JSON transcription results, with graceful fallback to plain text.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Pure Functional Utility</li>
 *   <li><b>Singleton / Scope:</b> N/A (Utility Class)</li>
 *   <li><b>Architectural Role:</b> Presentation Helper / Structured Result Parser</li>
 *   <li><b>Statefulness:</b> Stateless (Pure static functions)</li>
 * </ul>
 */
public final class TaskResultParser {

    public static final String KEY_SUMMARY = "Summary";
    public static final String KEY_TRANSCRIPTION = "Transcription";
    public static final String KEY_DESCRIPTION = "Description";

    private static final Pattern HTML_COMMENT = Pattern.compile("(?s)<!--.*?-->");
    private static final Pattern BR_TAG = Pattern.compile("(?i)</?br\\b[^>]*>");
    private static final Pattern KNOWN_TAG = Pattern.compile("(?i)</?(?:font|b|i|u|em|strong|div|span|p|br|a|h[1-6]|ul|ol|li|code|pre|table|tr|td|th|blockquote|hr|img|sub|sup|del|mark)\\b(?:[^\"'>]|\"[^\"]*\"|'[^']*')*>");

    private TaskResultParser() {}

    /**
     * Strips HTML formatting tags (such as <font color="...">...</font>) to extract pure plain text.
     */
    @NonNull
    public static String stripHtml(@Nullable String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        if (!input.contains("<") && !input.contains("&")) {
            return input;
        }
        String prepared = input.replaceAll("(?i)&lt;(/?(?:font|b|i|u|em|strong|div|span|p|br|a|h[1-6]|ul|ol|li|code|pre|table|tr|td|th|blockquote|hr|img|sub|sup|del|mark)\\b(?:(?!&lt;|&gt;)[\\s\\S])*?)&gt;", "<$1>");
        prepared = HTML_COMMENT.matcher(prepared).replaceAll("");
        prepared = BR_TAG.matcher(prepared).replaceAll("\n");
        prepared = KNOWN_TAG.matcher(prepared).replaceAll("");
        return Parser.unescapeEntities(prepared, false);
    }

    /**
     * Immutable parsed result distinguishing structured summary/transcription/description payloads from plain text.
     */
    public static final class ParsedTaskResult {
        public static final ParsedTaskResult EMPTY = new ParsedTaskResult("", "", "", "", false);

        @NonNull
        public final String summaryText;
        @NonNull
        public final String transcriptionText;
        @NonNull
        public final String descriptionText;
        @NonNull
        public final String plainResultText;
        public final boolean isStructured;

        public ParsedTaskResult(
                @NonNull String summaryText,
                @NonNull String transcriptionText,
                @NonNull String plainResultText,
                boolean isStructured
        ) {
            this(summaryText, transcriptionText, "", plainResultText, isStructured);
        }

        public ParsedTaskResult(
                @NonNull String summaryText,
                @NonNull String transcriptionText,
                @NonNull String descriptionText,
                @NonNull String plainResultText,
                boolean isStructured
        ) {
            this.summaryText = summaryText;
            this.transcriptionText = transcriptionText;
            this.descriptionText = descriptionText;
            this.plainResultText = plainResultText;
            this.isStructured = isStructured;
        }

        public boolean hasSummary() {
            return !summaryText.isEmpty();
        }

        public boolean hasTranscription() {
            return !transcriptionText.isEmpty();
        }

        public boolean hasDescription() {
            return !descriptionText.isEmpty();
        }

        /**
         * Returns the primary plain text to copy or share (prefers Transcription, then Description, then Summary, then raw fallback).
         */
        @NonNull
        public String getPrimaryText() {
            if (isStructured) {
                if (!transcriptionText.isEmpty()) {
                    return stripHtml(transcriptionText);
                }
                if (!descriptionText.isEmpty()) {
                    return stripHtml(descriptionText);
                }
                if (!summaryText.isEmpty()) {
                    return stripHtml(summaryText);
                }
            }
            return stripHtml(plainResultText);
        }

        /**
         * Returns all plain text contained in the result (concatenating Summary, Description, and Transcription if structured).
         */
        @NonNull
        public String getAllText() {
            if (isStructured) {
                StringBuilder sb = new StringBuilder();
                if (!summaryText.isEmpty()) {
                    sb.append(stripHtml(summaryText));
                }
                if (!descriptionText.isEmpty()) {
                    if (sb.length() > 0) sb.append("\n\n");
                    sb.append(stripHtml(descriptionText));
                }
                if (!transcriptionText.isEmpty()) {
                    if (sb.length() > 0) sb.append("\n\n");
                    sb.append(stripHtml(transcriptionText));
                }
                if (sb.length() > 0) {
                    return sb.toString();
                }
            }
            return stripHtml(plainResultText);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            ParsedTaskResult that = (ParsedTaskResult) o;
            return isStructured == that.isStructured
                    && Objects.equals(summaryText, that.summaryText)
                    && Objects.equals(transcriptionText, that.transcriptionText)
                    && Objects.equals(descriptionText, that.descriptionText)
                    && Objects.equals(plainResultText, that.plainResultText);
        }

        @Override
        public int hashCode() {
            return Objects.hash(summaryText, transcriptionText, descriptionText, plainResultText, isStructured);
        }
    }

    @NonNull
    public static ParsedTaskResult parse(@Nullable String rawResult) {
        if (rawResult == null || rawResult.isEmpty()) {
            return ParsedTaskResult.EMPTY;
        }

        String trimmed = rawResult.trim();
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            ParsedTaskResult parsed = tryParseJsonObject(trimmed);
            if (parsed != null) {
                return parsed;
            }
        }

        return new ParsedTaskResult("", "", rawResult, false);
    }

    @Nullable
    private static ParsedTaskResult tryParseJsonObject(@NonNull String json) {
        JsonCursor cursor = new JsonCursor(json);
        cursor.skipWhitespace();
        if (!cursor.consume('{')) {
            return null;
        }

        boolean hasSummaryKey = false;
        boolean hasTranscriptionKey = false;
        boolean hasDescriptionKey = false;
        String summary = "";
        String transcription = "";
        String description = "";

        cursor.skipWhitespace();
        if (cursor.peek() == '}') {
            return null;
        }

        while (!cursor.isAtEnd()) {
            cursor.skipWhitespace();
            String key = cursor.readString();
            if (key == null) {
                return null;
            }
            cursor.skipWhitespace();
            if (!cursor.consume(':')) {
                return null;
            }
            cursor.skipWhitespace();

            if (KEY_SUMMARY.equals(key)) {
                hasSummaryKey = true;
                String val = cursor.readValueAsOptionalString();
                if (val == null && !cursor.lastValueWasNullOrSkipped) {
                    return null;
                }
                if (val != null) {
                    summary = val.trim();
                }
            } else if (KEY_TRANSCRIPTION.equals(key)) {
                hasTranscriptionKey = true;
                String val = cursor.readValueAsOptionalString();
                if (val == null && !cursor.lastValueWasNullOrSkipped) {
                    return null;
                }
                if (val != null) {
                    transcription = val.trim();
                }
            } else if (KEY_DESCRIPTION.equals(key)) {
                hasDescriptionKey = true;
                String val = cursor.readValueAsOptionalString();
                if (val == null && !cursor.lastValueWasNullOrSkipped) {
                    return null;
                }
                if (val != null) {
                    description = val.trim();
                }
            } else {
                if (!cursor.skipValue()) {
                    return null;
                }
            }

            cursor.skipWhitespace();
            if (cursor.consume(',')) {
                continue;
            }
            if (cursor.consume('}')) {
                cursor.skipWhitespace();
                if (!cursor.isAtEnd()) {
                    return null;
                }
                break;
            }
            return null;
        }

        if ((hasSummaryKey || hasTranscriptionKey || hasDescriptionKey) && (!summary.isEmpty() || !transcription.isEmpty() || !description.isEmpty())) {
            return new ParsedTaskResult(summary, transcription, description, "", true);
        }
        return null;
    }

    private static final class JsonCursor {
        final String input;
        int index;
        boolean lastValueWasNullOrSkipped;

        JsonCursor(@NonNull String input) {
            this.input = input;
        }

        boolean isAtEnd() {
            return index >= input.length();
        }

        char peek() {
            return isAtEnd() ? '\0' : input.charAt(index);
        }

        void skipWhitespace() {
            while (!isAtEnd()) {
                char c = input.charAt(index);
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                    index++;
                } else {
                    break;
                }
            }
        }

        boolean consume(char expected) {
            if (!isAtEnd() && input.charAt(index) == expected) {
                index++;
                return true;
            }
            return false;
        }

        @Nullable
        String readString() {
            if (!consume('"')) {
                return null;
            }
            StringBuilder sb = new StringBuilder();
            while (!isAtEnd()) {
                char c = input.charAt(index++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c == '\\') {
                    if (isAtEnd()) {
                        return null;
                    }
                    char escaped = input.charAt(index++);
                    switch (escaped) {
                        case '"':
                            sb.append('"');
                            break;
                        case '\\':
                            sb.append('\\');
                            break;
                        case '/':
                            sb.append('/');
                            break;
                        case 'b':
                            sb.append('\b');
                            break;
                        case 'f':
                            sb.append('\f');
                            break;
                        case 'n':
                            sb.append('\n');
                            break;
                        case 'r':
                            sb.append('\r');
                            break;
                        case 't':
                            sb.append('\t');
                            break;
                        case 'u':
                            if (index + 4 > input.length()) {
                                return null;
                            }
                            String hex = input.substring(index, index + 4);
                            try {
                                sb.append((char) Integer.parseInt(hex, 16));
                            } catch (NumberFormatException e) {
                                return null;
                            }
                            index += 4;
                            break;
                        default:
                            return null;
                    }
                } else {
                    sb.append(c);
                }
            }
            return null;
        }

        @Nullable
        String readValueAsOptionalString() {
            lastValueWasNullOrSkipped = false;
            char c = peek();
            if (c == '"') {
                return readString();
            }
            if (input.startsWith("null", index)) {
                index += 4;
                lastValueWasNullOrSkipped = true;
                return null;
            }
            if (skipValue()) {
                lastValueWasNullOrSkipped = true;
                return null;
            }
            return null;
        }

        boolean skipValue() {
            skipWhitespace();
            char c = peek();
            if (c == '"') {
                return readString() != null;
            }
            if (c == '{') {
                index++;
                skipWhitespace();
                if (consume('}')) return true;
                while (!isAtEnd()) {
                    skipWhitespace();
                    if (readString() == null) return false;
                    skipWhitespace();
                    if (!consume(':')) return false;
                    if (!skipValue()) return false;
                    skipWhitespace();
                    if (consume(',')) continue;
                    return consume('}');
                }
                return false;
            }
            if (c == '[') {
                index++;
                skipWhitespace();
                if (consume(']')) return true;
                while (!isAtEnd()) {
                    if (!skipValue()) return false;
                    skipWhitespace();
                    if (consume(',')) continue;
                    return consume(']');
                }
                return false;
            }
            if (input.startsWith("true", index)) {
                index += 4;
                return true;
            }
            if (input.startsWith("false", index)) {
                index += 5;
                return true;
            }
            if (input.startsWith("null", index)) {
                index += 4;
                return true;
            }
            // Number
            int start = index;
            if (peek() == '-') index++;
            while (!isAtEnd()) {
                char nc = input.charAt(index);
                if ((nc >= '0' && nc <= '9') || nc == '.' || nc == 'e' || nc == 'E' || nc == '+' || nc == '-') {
                    index++;
                } else {
                    break;
                }
            }
            return index > start;
        }
    }
}
