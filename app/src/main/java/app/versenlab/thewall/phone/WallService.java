package app.versenlab.thewall.phone;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The part that holds. Told about every window change, it sends a held app to the
 * gate, a walled site to the gate, and a Settings page that could switch the Wall
 * off back out. A tick covers what events don't: a window ending while its app is
 * on screen, and split screen.
 */
public class WallService extends AccessibilityService {
    static volatile WallService live;

    private static final long TICK_MS = 3000;
    private static final long SCAN_MS = 60000;
    private static final long URL_CHECK_MS = 400;
    private static final long BOUNCE_DEBOUNCE_MS = 1500;
    private static final int GUARD_NODE_LIMIT = 150;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Store store;
    private String label;
    private Set<String> stopWords = new HashSet<>();
    private String foreground = "";
    private String lastBounceKey = "";
    private long lastBounceAt = 0;
    private long lastUrlCheck = 0;
    private long lastScan = 0;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            look();
            handler.postDelayed(this, TICK_MS);
        }
    };

    private final Runnable onChanged = () -> handler.post(this::look);

    private final BroadcastReceiver packages = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_PACKAGE_ADDED.equals(i.getAction()) && i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return;
            lastScan = SystemClock.elapsedRealtime();
            Phone.scan(WallService.this);
        }
    };

    @Override protected void onServiceConnected() {
        live = this;
        store = Store.get(this);
        label = getString(R.string.app_name);
        stopWords = readStopWords();
        store.listen(onChanged);
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_FULLY_REMOVED);
        f.addDataScheme("package");
        registerReceiver(packages, f, RECEIVER_NOT_EXPORTED);
        lastScan = SystemClock.elapsedRealtime();
        Phone.scan(this);
        handler.post(tick);
        WallApp.startWatchdog(this);
    }

    @Override public void onDestroy() {
        live = null;
        handler.removeCallbacksAndMessages(null);
        if (store != null) store.unlisten(onChanged);
        try {
            unregisterReceiver(packages);
        } catch (IllegalArgumentException ignored) {
        }
        super.onDestroy();
    }

    @Override public void onInterrupt() {}

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (store == null || e.getPackageName() == null) return;
        String pkg = e.getPackageName().toString();
        int type = e.getEventType();
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (!ignorable(pkg)) foreground = pkg;
            evaluate(pkg, e);
        } else if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            if (!pkg.equals(foreground)) return;
            if (SiteMatch.URL_BARS.containsKey(pkg) || Guard.SETTINGS_PACKAGES.contains(pkg)) evaluate(pkg, null);
        }
    }

    /** Panels over an app, not an app: they must not read as a change of app. */
    private boolean ignorable(String pkg) {
        return pkg.equals("com.android.systemui") || pkg.equals("android");
    }

    /** The tick: what's actually on screen now, whatever the events said. */
    private void look() {
        if (store == null) return;
        pruneAndClose();
        long elapsed = SystemClock.elapsedRealtime();
        if (elapsed - lastScan > SCAN_MS) {
            lastScan = elapsed;
            Phone.scan(this);
        }
        PowerManager pm = getSystemService(PowerManager.class);
        if (pm != null && !pm.isInteractive()) return;

        // Split screen shows two apps; only the active one is in the root window.
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows != null) {
            for (AccessibilityWindowInfo w : windows) {
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) continue;
                CharSequence p = root.getPackageName();
                if (p != null && !ignorable(p.toString())) {
                    if (w.isActive()) foreground = p.toString();
                    Policy.Gate g = appGate(p.toString());
                    if (g != null) {
                        bounce(g);
                        return;
                    }
                }
            }
        }
        if (!foreground.isEmpty()) evaluate(foreground, null);
    }

    private void pruneAndClose() {
        List<String> ended;
        synchronized (store) {
            ended = Policy.prune(store.state, store.now());
            if (!ended.isEmpty()) store.changed();
        }
        for (String key : ended) {
            if (key.startsWith("app:")) Phone.closeApp(this, key.substring(4));
        }
    }

    private Policy.Gate appGate(String pkg) {
        synchronized (store) {
            return Policy.appGate(store.state, pkg, store.now());
        }
    }

    private void evaluate(String pkg, AccessibilityEvent e) {
        if (pkg.equals(getPackageName()) || ignorable(pkg)) return;
        Policy.Gate g = appGate(pkg);
        if (g != null) {
            bounce(g);
            return;
        }
        if (Guard.SETTINGS_PACKAGES.contains(pkg)) {
            guardSettings(e);
            return;
        }
        String barId = SiteMatch.URL_BARS.get(pkg);
        if (barId != null) checkUrlBar(pkg, barId);
    }

    // --- sites ---------------------------------------------------------------------

    private void checkUrlBar(String pkg, String barId) {
        long t = SystemClock.elapsedRealtime();
        if (t - lastUrlCheck < URL_CHECK_MS) return;
        lastUrlCheck = t;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        List<AccessibilityNodeInfo> bars = root.findAccessibilityNodeInfosByViewId(pkg + ":id/" + barId);
        for (AccessibilityNodeInfo bar : bars) {
            // A bar being typed in isn't where the browser is, it's where it might go.
            if (bar.isFocused() || bar.getText() == null) continue;
            String host = SiteMatch.normalize(bar.getText().toString());
            Policy.Gate g;
            synchronized (store) {
                g = Policy.siteGate(store.state, host, store.now());
            }
            if (g != null) {
                bounce(g);
                return;
            }
        }
    }

    // --- the guard on Settings -----------------------------------------------------

    private void guardSettings(AccessibilityEvent e) {
        synchronized (store) {
            if (!store.state.armed || store.now() < store.state.settingsUntil) return;
        }
        boolean hit = e != null && !e.getText().isEmpty() && Guard.titleIs(e.getText().get(0), label);
        if (!hit) {
            Guard.Screen screen = new Guard.Screen(label, stopWords);
            walk(getRootInActiveWindow(), screen, new int[] {0});
            hit = screen.isAboutTheWall();
        }
        if (hit) {
            performGlobalAction(GLOBAL_ACTION_HOME);
            Toast.makeText(this, "The Wall's own settings need the settings door", Toast.LENGTH_SHORT).show();
        }
    }

    private void walk(AccessibilityNodeInfo node, Guard.Screen screen, int[] count) {
        if (node == null || count[0]++ > GUARD_NODE_LIMIT) return;
        screen.see(node.getViewIdResourceName(), node.getText());
        for (int i = 0; i < node.getChildCount(); i++) walk(node.getChild(i), screen, count);
    }

    /** "Force stop" as the Settings app itself words it on this phone, plus the two we know. */
    private Set<String> readStopWords() {
        Set<String> words = new HashSet<>(Arrays.asList("Force stop", "Forcer l'arrêt"));
        for (String pkg : Guard.SETTINGS_PACKAGES) {
            try {
                Resources res = createPackageContext(pkg, 0).getResources();
                int id = res.getIdentifier("force_stop", "string", pkg);
                if (id != 0) words.add(res.getString(id));
            } catch (PackageManager.NameNotFoundException | Resources.NotFoundException ignored) {
            }
        }
        return words;
    }

    // --- the gate --------------------------------------------------------------------

    private void bounce(Policy.Gate g) {
        long t = SystemClock.elapsedRealtime();
        if (g.key().equals(lastBounceKey) && t - lastBounceAt < BOUNCE_DEBOUNCE_MS) return;
        lastBounceKey = g.key();
        lastBounceAt = t;
        // The gate covers the app. Going home here would race it and close the gate;
        // the gate goes home itself on "not now".
        startActivity(GateActivity.intentFor(this, g.kind, g.id));
    }
}
