package android.net;

import java.io.File;
import java.util.Collections;
import java.util.List;

public class TestUri extends Uri {
    private final File file;

    public TestUri(File file) {
        this.file = file;
    }

    @Override public String getScheme() { return "file"; }
    @Override public boolean isRelative() { return false; }
    @Override public boolean isOpaque() { return false; }
    @Override public boolean isHierarchical() { return true; }
    @Override public String getSchemeSpecificPart() { return "//" + file.getAbsolutePath(); }
    @Override public String getEncodedSchemeSpecificPart() { return getSchemeSpecificPart(); }
    @Override public String getAuthority() { return null; }
    @Override public String getEncodedAuthority() { return null; }
    @Override public String getUserInfo() { return null; }
    @Override public String getEncodedUserInfo() { return null; }
    @Override public String getHost() { return null; }
    @Override public int getPort() { return -1; }
    @Override public String getPath() { return file.getAbsolutePath(); }
    @Override public String getEncodedPath() { return file.getAbsolutePath(); }
    @Override public String getQuery() { return null; }
    @Override public String getEncodedQuery() { return null; }
    @Override public String getFragment() { return null; }
    @Override public String getEncodedFragment() { return null; }
    @Override public List<String> getPathSegments() { return Collections.emptyList(); }
    @Override public String getLastPathSegment() { return file.getName(); }
    @androidx.annotation.NonNull
    @Override public String toString() { return "file://" + file.getAbsolutePath(); }
    @Override public Builder buildUpon() { return null; }
    @Override public int compareTo(Uri o) { return 0; }
    @Override public int describeContents() { return 0; }
    @Override public void writeToParcel(@androidx.annotation.NonNull android.os.Parcel dest, int flags) {}
}
