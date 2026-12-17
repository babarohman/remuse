package id.museku.pro;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Tile Quick Settings: ketuk untuk membuka Broadcast. */
public class QuickTileService extends TileService {
    @Override public void onStartListening() {
        Tile tile = getQsTile();
        if (tile == null) return;
        int working = 0;
        for (int slot = 1; slot <= Store.SLOT_TOTAL; slot++)
            if (Store.slotUsed(this, slot) && Store.work(this, slot).optBoolean("working", false)) working++;
        tile.setLabel("MuseKu Broadcast");
        if (Build.VERSION.SDK_INT >= 29)
            tile.setSubtitle(working > 0
                    ? Store.countLabel(this, working, "akun", "account", "accounts")
                            + Store.t(this, " bekerja", " working")
                    : Store.t(this, "Kirim ke banyak akun", "Send to many accounts"));
        tile.setState(Tile.STATE_INACTIVE);
        tile.updateTile();
    }
    @Override public void onClick() {
        Intent bc = new Intent(this, BroadcastActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent pi = PendingIntent.getActivity(this, 44, bc,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            startActivityAndCollapse(pi);
        } else {
            startActivityAndCollapse(bc);
        }
    }
}
