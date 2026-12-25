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

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FilenameFilter;
import java.nio.file.Path;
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
    private static final Set<String> IMAGE_EXTENSIONS;
    private static final Set<String> TEXT_EXTENSIONS;
    private static final Set<String> AUDIO_VIDEO_EXTENSIONS;

    static {
        Map<String, String> map = new HashMap<>();
        // Audio
        map.put("wav", "audio/wav");
        map.put("mp3", "audio/mpeg");
        map.put("aac", "audio/aac");
        map.put("ogg", "audio/ogg");
        map.put("flac", "audio/flac");
        map.put("m4a", "audio/mp4");
        map.put("opus", "audio/opus");
        // Video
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
        // Image
        map.put("jpg", "image/jpeg");
        map.put("jpeg", "image/jpeg");
        map.put("png", "image/png");
        map.put("webp", "image/webp");
        map.put("gif", "image/gif");
        map.put("bmp", "image/bmp");
        map.put("heic", "image/heic");
        map.put("heif", "image/heif");
        // Text
        map.put("txt", "text/plain");
        map.put("md", "text/markdown");
        map.put("json", "application/json");
        map.put("csv", "text/csv");
        map.put("log", "text/x-log");
        EXTENSION_TO_MIME_TYPE = Collections.unmodifiableMap(map);

        Set<String> imgSet = new HashSet<>();
        imgSet.add("jpg"); imgSet.add("jpeg"); imgSet.add("png"); imgSet.add("webp");
        imgSet.add("gif"); imgSet.add("bmp"); imgSet.add("heic"); imgSet.add("heif");
        IMAGE_EXTENSIONS = Collections.unmodifiableSet(imgSet);

        Set<String> txtSet = new HashSet<>();
        txtSet.add("txt"); txtSet.add("md"); txtSet.add("json"); txtSet.add("csv"); txtSet.add("log");
        TEXT_EXTENSIONS = Collections.unmodifiableSet(txtSet);

        Set<String> avSet = new HashSet<>();
        avSet.add("wav"); avSet.add("mp3"); avSet.add("aac"); avSet.add("ogg"); avSet.add("flac");
        avSet.add("m4a"); avSet.add("opus"); avSet.add("mp4"); avSet.add("m4v"); avSet.add("mkv");
        avSet.add("avi"); avSet.add("mov"); avSet.add("3gp"); avSet.add("3g2"); avSet.add("webm");
        avSet.add("flv"); avSet.add("wmv"); avSet.add("ogv"); avSet.add("divx");
        AUDIO_VIDEO_EXTENSIONS = Collections.unmodifiableSet(avSet);
    }

    public static final Set<String> SUPPORTED_MEDIA_EXTENSIONS;
    static {
        Set<String> set = new HashSet<>();
        for (String ext : EXTENSION_TO_MIME_TYPE.keySet()) {
            set.add("." + ext);
        }
        SUPPORTED_MEDIA_EXTENSIONS = Collections.unmodifiableSet(set);
    }

    public static final FilenameFilter AUDIO_FILE_FILTER = (dir, name) -> isAudioVideoFile(name);
    public static final FilenameFilter SUPPORTED_FILE_FILTER = (dir, name) -> isSupportedFile(name);

    public static boolean isSupportedFile(String name) {
        if (name == null) return false;
        String fileName = new File(name).getName();
        String lower = fileName.toLowerCase(Locale.ROOT);
        int lastDot = lower.lastIndexOf('.');
        if (lastDot == -1) return false;
        String ext = lower.substring(lastDot + 1);
        return EXTENSION_TO_MIME_TYPE.containsKey(ext);
    }

    public static boolean isSupportedMediaFile(String name) {
        return isSupportedFile(name);
    }

    public static boolean isImageFile(String name) {
        if (name == null) return false;
        String fileName = new File(name).getName();
        String lower = fileName.toLowerCase(Locale.ROOT);
        int lastDot = lower.lastIndexOf('.');
        if (lastDot == -1) return false;
        String ext = lower.substring(lastDot + 1);
        return IMAGE_EXTENSIONS.contains(ext);
    }

    public static boolean isTextFile(String name) {
        if (name == null) return false;
        String fileName = new File(name).getName();
        String lower = fileName.toLowerCase(Locale.ROOT);
        int lastDot = lower.lastIndexOf('.');
        if (lastDot == -1) return false;
        String ext = lower.substring(lastDot + 1);
        return TEXT_EXTENSIONS.contains(ext);
    }

    public static boolean isAudioVideoFile(String name) {
        if (name == null) return false;
        String fileName = new File(name).getName();
        String lower = fileName.toLowerCase(Locale.ROOT);
        int lastDot = lower.lastIndexOf('.');
        if (lastDot == -1) return false;
        String ext = lower.substring(lastDot + 1);
        return AUDIO_VIDEO_EXTENSIONS.contains(ext);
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

    public interface FileRenameValidator {
        boolean canRename(File file, File newFile);
    }

    public static void showRenameDialog(Context context, File file, OnFileRenamedListener listener) {
        showRenameDialog(context, file, null, listener);
    }

    public static void showRenameDialog(Context context, File file, @Nullable FileRenameValidator validator, OnFileRenamedListener listener) {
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
                        if (!extension.isEmpty() && newBaseName.toLowerCase(Locale.ROOT).endsWith(extension.toLowerCase(Locale.ROOT))) {
                            newBaseName = newBaseName.substring(0, newBaseName.length() - extension.length()).trim();
                        }
                        if (!newBaseName.isEmpty()) {
                            String newName = newBaseName + extension;
                            if (!newName.equals(file.getName())) {
                                File newFile = new File(file.getParentFile(), newName);
                                if (validator != null && !validator.canRename(file, newFile)) {
                                    return;
                                }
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

    public static boolean isFileInDirectory(@Nullable File file, @NonNull File directory) {
        if (file == null || !file.isFile() || !directory.isDirectory()) {
            return false;
        }
        try {
            Path fileCanonicalPath = file.getCanonicalFile().toPath().normalize();
            Path dirCanonicalPath = directory.getCanonicalFile().toPath().normalize();
            return fileCanonicalPath.startsWith(dirCanonicalPath);
        } catch (Exception e) {
            try {
                Path filePath = file.getAbsoluteFile().toPath().normalize();
                Path dirPath = directory.getAbsoluteFile().toPath().normalize();
                return filePath.startsWith(dirPath);
            } catch (Exception ignored) {
                return false;
            }
        }
    }

    @Nullable
    public static File getFileFromUri(@Nullable Uri uri) {
        if (uri == null) {
            return null;
        }
        String path = uri.getPath();
        if (path != null && !path.isEmpty()) {
            File file = new File(path);
            if (file.exists() && file.isFile()) {
                return file;
            }
            if (path.startsWith("/") && path.length() > 2 && path.charAt(2) == ':') {
                File winFile = new File(path.substring(1));
                if (winFile.exists() && winFile.isFile()) {
                    return winFile;
                }
            }
        }
        String uriStr = uri.toString();
        if (uriStr.startsWith("file:")) {
            String rawPath = Uri.decode(uriStr.substring(5));
            if (rawPath.startsWith("///")) {
                rawPath = rawPath.substring(2);
            } else if (rawPath.startsWith("//")) {
                rawPath = rawPath.substring(2);
            }
            if (!rawPath.isEmpty()) {
                File fileFromStr = new File(rawPath);
                if (fileFromStr.exists() && fileFromStr.isFile()) {
                    return fileFromStr;
                }
                if (rawPath.startsWith("/") && rawPath.length() > 2 && rawPath.charAt(2) == ':') {
                    File winFile = new File(rawPath.substring(1));
                    if (winFile.exists() && winFile.isFile()) {
                        return winFile;
                    }
                }
            }
        }
        return null;
    }

    @Nullable
    public static File resolveFileFromUriIfInDirectory(@Nullable Uri uri, @NonNull File directory) {
        File file = getFileFromUri(uri);
        if (isFileInDirectory(file, directory)) {
            return file;
        }
        return null;
    }
}
