package com.bangprint.t02;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * 极简 FileProvider：只暴露 cache/shared 目录，用于把待编辑图片交给系统图片编辑器。
 * 避免引入 AndroidX，只实现 openFile / query / getType。
 */
public class SimpleFileProvider extends ContentProvider {

    public static final String AUTHORITY = "com.bangprint.t02.fileprovider";

    public static Uri uriFor(String name) {
        return Uri.parse("content://" + AUTHORITY + "/shared/" + name);
    }

    private File fileFor(Uri uri) throws FileNotFoundException {
        if (uri.getPathSegments().size() != 2 || !"shared".equals(uri.getPathSegments().get(0))) {
            throw new FileNotFoundException("invalid uri: " + uri);
        }
        String name = uri.getPathSegments().get(1);
        if (name.contains("/") || name.contains("..")) {
            throw new FileNotFoundException("invalid name");
        }
        File dir = new File(getContext().getCacheDir(), "shared");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new FileNotFoundException("cannot create cache dir");
        }
        return new File(dir, name);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(fileFor(uri), ParcelFileDescriptor.parseMode(mode));
    }

    @Override
    public String getType(Uri uri) {
        return "image/png";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        String name = uri.getLastPathSegment();
        long size = 0;
        try {
            size = fileFor(uri).length();
        } catch (FileNotFoundException ignored) {
        }
        String[] cols = projection != null ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cursor = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = name;
            else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = size;
            else row[i] = null;
        }
        cursor.addRow(row);
        return cursor;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
        return 0;
    }
}
