package il.co.bensavit.beep.data;

import java.io.File;

/**
 * Value object encapsulating audio file history item metadata (File handle, duration string, creation timestamp).
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Data Model - Read-only value object</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (Value Object instance)</li>
 *   <li><b>Architectural Role:</b> Audio File History Item Data Model</li>
 *   <li><b>Statefulness:</b> Immutable Data Model</li>
 * </ul>
 */
public class HistoryItem {
    private final File file;
    private final String duration;
    private final long date;

    public HistoryItem(File file, String duration, long date) {
        this.file = file;
        this.duration = duration;
        this.date = date;
    }

    public File getFile() {
        return file;
    }

    public String getDuration() {
        return duration;
    }

    public long getDate() {
        return date;
    }

    public String getName() {
        return file.getName();
    }
}
