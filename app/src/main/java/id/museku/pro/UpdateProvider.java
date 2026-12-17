package id.museku.pro;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;

/** Penyedia file APK update untuk installer. */
public class UpdateProvider extends android.content.ContentProvider {
    @Override public boolean onCreate() { return true; }
    @Override public android.database.Cursor query(android.net.Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(android.net.Uri u) { return "application/vnd.android.package-archive"; }
    @Override public android.net.Uri insert(android.net.Uri u, android.content.ContentValues v) { return null; }
    @Override public int delete(android.net.Uri u, String s, String[] a) { return 0; }
    @Override public int update(android.net.Uri u, android.content.ContentValues v, String s, String[] a) { return 0; }
    @Override public android.os.ParcelFileDescriptor openFile(android.net.Uri uri, String mode) throws java.io.FileNotFoundException {
        File f = new File(getContext().getCacheDir(), "update.apk");
        return android.os.ParcelFileDescriptor.open(f, android.os.ParcelFileDescriptor.MODE_READ_ONLY);
    }
}
