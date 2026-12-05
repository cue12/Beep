package il.co.bensavit.beep.utils;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.util.TypedValue;
import android.webkit.MimeTypeMap;
import android.widget.FrameLayout;
import android.widget.Toast;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.io.File;
import java.io.FilenameFilter;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import il.co.bensavit.beep.R;

/**
 * File system utility functions for MIME type detection, file renaming, and URI content handling.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Utility</li>
 *   <li><b>Singleton / Scope:</b> N/A (Utility Class)</li>
 *   <li><b>Architectural Role:</b> Utility / File System Operations</li>
 *   <li><b>Statefulness:</b> Stateless</li>
 * </ul>
 */
public class FileUtils {
    private static final String TAG = "FileUtils";

    private static final Map<String, String> EXTENSION_TO_MIME_TYPE;
    static {
        Map<String, String> map = new HashMap<>();
        map.put("wav", "audio/wav");
        map.put("mp3", "audio/mpeg");
        map.put("aac", "audio/aac");
        map.put("ogg", "audio/ogg");
        map.put("flac", "audio/flac");
        map.put("m4a", "audio/mp4");
        map.put("opus", "audio/opus");
        map.put("mp4", "video/mp4");
        map.put("m4v", "video/mp4");
        map.put("mkv", "video/x-matroska");
        map.put("avi", "video/x-msvideo");
        map.put("mov", "video/quicktime");
        map.put("3gp", "video/3gpp");
        map.put("3g2", "video/3gpp");
        map.put("webm", "video/webm");
        map.put("flv", "video/x-flv");
        map.put("wmv", "video/x-ms-wmv");
        map.put("ogv", "video/ogg");
        map.put("divx", "video/divx");
        EXTENSION_TO_MIME_TYPE = Collections.unmodifiableMap(map);
    }

    public static final Set<String> SUPPORTED_MEDIA_EXTENSIONS;
    static {
        Set<String> set = new HashSet<>();
        for (String ext : EXTENSION_TO_MIME_TYPE.keySet()) {
            set.add("." + ext);
        }
        SUPPORTED_MEDIA_EXTENSIONS = Collections.unmodifiableSet(set);
    }

    public static final FilenameFilter AUDIO_FILE_FILTER = (dir, name) -> isSupportedMediaFile(name);

    public static boolean isSupportedMediaFile(String name) {
        if (name == null) return false;
        String fileName = new File(name).getName();
        String lower = fileName.toLowerCase(Locale.ROOT);
        int lastDot = lower.lastIndexOf('.');
        if (lastDot == -1) return false;
        String ext = lower.substring(lastDot + 1);
        return EXTENSION_TO_MIME_TYPE.containsKey(ext);
    }

    public static String getMimeType(File file) {
        if (file == null) return "audio/wav";
        return getMimeType(file.getName());
    }

    public static String getMimeType(String fileName) {
        if (fileName == null) return "audio/wav";
        String simpleName = new File(fileName).getName();
        String lower = simpleName.toLowerCase(Locale.ROOT);
        int lastDot = lower.lastIndexOf('.');
        if (lastDot == -1 || lastDot == lower.length() - 1) {
            return "audio/wav";
        }
        String ext = lower.substring(lastDot + 1);

        String mime = EXTENSION_TO_MIME_TYPE.get(ext);
        if (mime != null) {
            return mime;
        }

        String systemMime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return systemMime != null ? systemMime : "audio/wav";
    }

    public interface OnFileRenamedListener {
        void onFileRenamed(File newFile);
    }

    public static void showRenameDialog(Context context, File file, OnFileRenamedListener listener) {
        String originalName = file.getName();
        int dotIndex = originalName.lastIndexOf('.');
        String baseName = (dotIndex > 0) ? originalName.substring(0, dotIndex) : originalName;
        String extension = (dotIndex > 0) ? originalName.substring(dotIndex) : "";

        FrameLayout container = new FrameLayout(context);
        int paddingHorizontal = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 24, context.getResources().getDisplayMetrics());
        int paddingVertical = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 8, context.getResources().getDisplayMetrics());
        container.setPadding(paddingHorizontal, paddingVertical, paddingHorizontal, 0);

        TextInputLayout inputLayout = new TextInputLayout(context);
        if (!extension.isEmpty()) {
            inputLayout.setSuffixText(extension);
        }

        TextInputEditText input = new TextInputEditText(inputLayout.getContext());
        input.setText(baseName);
        input.setSelectAllOnFocus(true);
        input.setSingleLine(true);

        inputLayout.addView(input);
        container.addView(inputLayout);

        new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.rename_file_title)
                .setView(container)
                .setPositiveButton(R.string.rename, (dialog, which) -> {
                    String newBaseName = input.getText() != null ? input.getText().toString().trim() : "";
                    if (!newBaseName.isEmpty()) {
                        if (!extension.isEmpty() && newBaseName.toLowerCase().endsWith(extension.toLowerCase())) {
                            newBaseName = newBaseName.substring(0, newBaseName.length() - extension.length()).trim();
                        }
                        if (!newBaseName.isEmpty()) {
                            String newName = newBaseName + extension;
                            if (!newName.equals(file.getName())) {
                                File newFile = new File(file.getParentFile(), newName);
                                if (file.renameTo(newFile)) {
                                    if (listener != null) {
                                        listener.onFileRenamed(newFile);
                                    }
                                } else {
                                    Toast.makeText(context, R.string.rename_failed, Toast.LENGTH_SHORT).show();
                                }
                            }
                        }
                    }
                })
                .setNegativeButton(R.string.button_cancel, null)
                .show();
    }

    public static String getFileName(Context context, Uri uri) {
        String result = null;
        if ("content".equals(uri.getScheme())) {
            try (Cursor cursor = context.getContentResolver().query(uri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (index != -1) {
                        result = cursor.getString(index);
                    }
                }
            } catch (Exception e) {
                Logger.e(TAG, "Error getting filename from content URI", e);
            }
        }
        if (result == null) {
            result = uri.getPath();
            if (result != null) {
                int cut = result.lastIndexOf('/');
                if (cut != -1) {
                    result = result.substring(cut + 1);
                }
            }
        }
        if (result != null) {
            // Sanitize illegal filesystem characters while preserving Unicode/non-Latin letters and numbers
            result = result.replaceAll("[\u0000-\u001F/\\\\:*?\"<>|]", "_");
        }
        return result;
    }
}
