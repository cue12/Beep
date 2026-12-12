package il.co.bensavit.beep.ui;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

/**
 * Single-responsibility manager for transient user message queues (snackbars/toasts)
 * and UI navigation event state (log window request).
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread / Thread-Safe - Safely posts LiveData updates from any thread</li>
 *   <li><b>Singleton / Scope:</b> ViewModel-Scoped (Owned by MainViewModel)</li>
 *   <li><b>Architectural Role:</b> Presentation Manager / UI Message &amp; Navigation Event Controller</li>
 *   <li><b>Statefulness:</b> Stateful (Holds active user message and log window visibility LiveData)</li>
 * </ul>
 */
public class UiMessageManager {

    public static class UserMessage {
        public final String message;
        public final String actionLabel;
        public final Runnable actionRunnable;

        public UserMessage(@NonNull String message) {
            this(message, null, null);
        }

        public UserMessage(@NonNull String message, @Nullable String actionLabel, @Nullable Runnable actionRunnable) {
            this.message = message;
            this.actionLabel = actionLabel;
            this.actionRunnable = actionRunnable;
        }
    }

    private final MutableLiveData<UserMessage> _userMessage = new MutableLiveData<>(null);
    public final LiveData<UserMessage> userMessage = _userMessage;

    private final MutableLiveData<Boolean> _showLogWindow = new MutableLiveData<>(false);
    public final LiveData<Boolean> showLogWindow = _showLogWindow;

    public void clearUserMessage() {
        if (isOnMainThread()) {
            _userMessage.setValue(null);
        } else {
            _userMessage.postValue(null);
        }
    }

    public void showUserMessage(@NonNull String message) {
        showUserMessage(message, null, null);
    }

    public void showUserMessage(@NonNull String message, @Nullable String actionLabel, @Nullable Runnable actionRunnable) {
        UserMessage msg = new UserMessage(message, actionLabel, actionRunnable);
        if (isOnMainThread()) {
            _userMessage.setValue(msg);
        } else {
            _userMessage.postValue(msg);
        }
    }

    public void requestShowLogWindow() {
        if (isOnMainThread()) {
            _showLogWindow.setValue(true);
        } else {
            _showLogWindow.postValue(true);
        }
    }

    public void onLogWindowShown() {
        if (isOnMainThread()) {
            _showLogWindow.setValue(false);
        } else {
            _showLogWindow.postValue(false);
        }
    }

    private static boolean isOnMainThread() {
        android.os.Looper mainLooper = android.os.Looper.getMainLooper();
        return mainLooper != null && android.os.Looper.myLooper() == mainLooper;
    }
}
