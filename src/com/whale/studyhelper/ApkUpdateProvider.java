package com.whale.studyhelper;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * 纯原生只读 APK 更新 FileProvider（零 AndroidX 依赖）。
 * 严格限定仅暴露私有缓存目录 updates/latest.apk 的只读句柄，杜绝任意路径穿越。
 */
public final class ApkUpdateProvider extends ContentProvider {
    static final String AUTHORITY = "com.whale.studyhelper.apkprovider";
    static final Uri APK_URI = Uri.parse("content://" + AUTHORITY + "/latest.apk");
    static final String APK_MIME = "application/vnd.android.package-archive";

    static File apkFile(Context ctx) {
        File dir = new File(ctx.getCacheDir(), "updates");
        return new File(dir, "latest.apk");
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    private File resolveAllowedFile(Uri uri) throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null || uri == null) throw new FileNotFoundException("no_context");
        if (!"/latest.apk".equals(uri.getPath())) {
            throw new FileNotFoundException("forbidden_path");
        }
        File f = apkFile(ctx);
        if (!f.isFile()) throw new FileNotFoundException("apk_not_found");
        return f;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) {
            throw new SecurityException("Read-only provider");
        }
        return ParcelFileDescriptor.open(resolveAllowedFile(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return (uri != null && "/latest.apk".equals(uri.getPath())) ? APK_MIME : null;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File f;
        try {
            f = resolveAllowedFile(uri);
        } catch (FileNotFoundException e) {
            return new MatrixCursor(new String[0]);
        }
        String[] cols = (projection != null && projection.length > 0)
                ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) {
                row[i] = "StudyWhale-update.apk";
            } else if (OpenableColumns.SIZE.equals(cols[i])) {
                row[i] = Long.valueOf(f.length());
            } else {
                row[i] = null;
            }
        }
        MatrixCursor mc = new MatrixCursor(cols, 1);
        mc.addRow(row);
        return mc;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException("Read-only"); }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { throw new UnsupportedOperationException("Read-only"); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { throw new UnsupportedOperationException("Read-only"); }
}
