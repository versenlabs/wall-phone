package app.versenlab.thewall.phone;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Getting here at all starts the app, and WallApp starts the watchdog. */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context ctx, Intent intent) {
        WallApp.startWatchdog(ctx);
    }
}
