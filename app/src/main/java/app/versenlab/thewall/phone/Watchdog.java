package app.versenlab.thewall.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;

/**
 * Turning the accessibility service off in Settings turns it straight back on:
 * the setting is watched, and WRITE_SECURE_SETTINGS (granted once over adb) lets
 * us rewrite it from here, with no PC. The one exception is the settings door's
 * own window, which is how you switch it off on purpose.
 */
public class Watchdog extends Service {
    private static final String CHANNEL = "wall";
    private static final int NOTE_ID = 1;
    private static final long CHECK_MS = 5000;
    private static final int UNBOUND_CHECKS_ALLOWED = 3;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private int unboundChecks = 0;

    private final Runnable check = new Runnable() {
        @Override public void run() {
            ensure();
            handler.postDelayed(this, CHECK_MS);
        }
    };

    private final ContentObserver observer = new ContentObserver(handler) {
        @Override public void onChange(boolean selfChange, Uri uri) {
            ensure();
        }
    };

    private void ensure() {
        Store store = Store.get(this);
        boolean holding;
        synchronized (store) {
            State s = store.state;
            holding = s.armed && store.now() >= s.settingsUntil;
        }
        boolean listed = Phone.serviceEnabled(this) && accessibilityOn();
        if (!listed) {
            // Switched off: undone while holding, and the user's choice otherwise.
            if (holding) Phone.enableService(this);
            unboundChecks = 0;
        } else if (WallService.live != null) {
            unboundChecks = 0;
        } else if (++unboundChecks >= UNBOUND_CHECKS_ALLOWED) {
            // Listed but not running: after a force-stop, or the app being disabled and
            // enabled again, Android doesn't rebind it until the setting's value changes.
            Phone.rebindService(this);
            unboundChecks = 0;
        }
    }

    private boolean accessibilityOn() {
        return Settings.Secure.getInt(getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1;
    }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "The Wall", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, PanelActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification note = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_note)
                .setContentTitle("The Wall is holding")
                .setContentIntent(open)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTE_ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTE_ID, note);
        }
        getContentResolver().registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, observer);
        getContentResolver().registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ACCESSIBILITY_ENABLED), false, observer);
        handler.post(check);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        getContentResolver().unregisterContentObserver(observer);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
