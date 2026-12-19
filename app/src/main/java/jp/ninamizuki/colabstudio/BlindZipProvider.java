package jp.ninamizuki.colabstudio;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;

/** Read-only, grant-scoped access to the ZIP export cache, never to generated PNGs. */
public final class BlindZipProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    private File fileFor(Uri uri) {
        if (getContext() == null || uri == null || !"content".equals(uri.getScheme())
                || !(getContext().getPackageName()+".blindshare").equals(uri.getAuthority())
                || uri.getPathSegments().size()!=1) {
            throw new IllegalArgumentException("Invalid ZIP URI");
        }
        String name=uri.getLastPathSegment();
        if (name==null || !name.matches("blind-[a-f0-9-]{36}-[a-f0-9-]{36}\\.zip")) {
            throw new IllegalArgumentException("Invalid ZIP name");
        }
        return new File(new File(getContext().getCacheDir(),"blind-share"),name);
    }

    @Override public String getType(Uri uri) { fileFor(uri); return "application/zip"; }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] selectionArgs, String sortOrder) {
        File file=fileFor(uri);
        String[] columns=projection==null ? new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;
        MatrixCursor cursor=new MatrixCursor(columns,1);
        if (file.isFile()) {
            Object[] row=new Object[columns.length];
            for(int i=0;i<columns.length;i++) {
                if(OpenableColumns.DISPLAY_NAME.equals(columns[i]))row[i]=file.getName();
                else if(OpenableColumns.SIZE.equals(columns[i]))row[i]=file.length();
            }
            cursor.addRow(row);
        }
        return cursor;
    }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("Read only");
        File file=fileFor(uri);
        if (!file.isFile()) throw new FileNotFoundException("ZIP not found");
        return ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException("Read only"); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException("Read only"); }
    @Override public int update(Uri uri, ContentValues values, String selection,String[] args) { throw new UnsupportedOperationException("Read only"); }
}
