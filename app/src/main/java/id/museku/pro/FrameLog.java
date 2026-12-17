package id.museku.pro;

import android.content.Context;
import android.view.Choreographer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * v1.12.0 log jeda frame diagnostik (pelajaran clean-room AnrTrace
 * bedah Musenatix v1.1.2): jeda frame >=100ms dicatat berbatas ukuran
 * ke frame_gaps.log, tampil di Diagnostik. Tanpa isi pesan/data akun.
 */
public final class FrameLog {
    private FrameLog() {}
    private static boolean running = false;
    private static long lastFrameNs = 0;

    static synchronized void start(Context c) {
        if (running) return;
        running = true;
        Context app = c.getApplicationContext();
        Choreographer.getInstance().postFrameCallback(new Choreographer.FrameCallback() {
            @Override public void doFrame(long frameTimeNs) {
                if (lastFrameNs > 0) {
                    long gapMs = (frameTimeNs - lastFrameNs) / 1_000_000L;
                    if (Features.frameGapWorthLogging(gapMs)) append(app, gapMs);
                }
                lastFrameNs = frameTimeNs;
                if (running) Choreographer.getInstance().postFrameCallback(this);
            }
        });
    }

    private static void append(Context c, long gapMs) {
        try {
            String stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                    .format(new Date());
            String old = Store.read(c, "frame_gaps.log", "");
            String next = old + stamp + " frame-gap " + gapMs + " ms\n";
            if (next.length() > 8192) next = next.substring(next.length() - 8192);
            Store.write(c, "frame_gaps.log", next);
        } catch (Exception ignored) {}
    }
}
