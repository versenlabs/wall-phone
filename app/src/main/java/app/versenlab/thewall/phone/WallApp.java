package app.versenlab.thewall.phone;

import android.app.Application;
import android.content.Intent;

public class WallApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        Store.get(this);
        startWatchdog(this);
    }

    /** Safe to call often. A blocked start (rare, from the background) is retried by the next caller. */
    static void startWatchdog(android.content.Context ctx) {
        try {
            ctx.startForegroundService(new Intent(ctx, Watchdog.class));
        } catch (RuntimeException e) {
            android.util.Log.w("Wall", "watchdog start refused: " + e.getMessage());
        }
    }
}
