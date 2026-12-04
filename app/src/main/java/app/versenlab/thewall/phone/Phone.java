package app.versenlab.thewall.phone;

import android.Manifest;
import android.app.ActivityManager;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.provider.Settings;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The Android half of what Policy decides from: which apps exist, what we've been granted. */
final class Phone {
    private Phone() {}

    /** Brings the holds up to date with the installed apps. Returns true if anything changed. */
    static boolean scan(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        Set<String> installed = new HashSet<>();
        Map<String, String> labels = new HashMap<>();
        for (ApplicationInfo info : pm.getInstalledApplications(0)) {
            installed.add(info.packageName);
        }
        Set<String> launchable = new HashSet<>();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo r : pm.queryIntentActivities(launcher, PackageManager.MATCH_ALL)) {
            launchable.add(r.activityInfo.packageName);
            labels.put(r.activityInfo.packageName, String.valueOf(r.loadLabel(pm)));
        }
        Set<String> browsers = browsers(pm);
        for (String pkg : browsers) if (!labels.containsKey(pkg)) labels.put(pkg, labelOf(pm, pkg));
        for (String pkg : Policy.ALWAYS_HELD) if (installed.contains(pkg) && !labels.containsKey(pkg)) labels.put(pkg, labelOf(pm, pkg));

        Store store = Store.get(ctx);
        synchronized (store) {
            boolean changed = Policy.scan(store.state, installed, launchable, browsers, labels, neverHeld(ctx));
            if (changed) store.changed();
            return changed;
        }
    }

    /** Anything that answers an https link. The chooser and the stub resolver aren't browsers. */
    static Set<String> browsers(PackageManager pm) {
        Set<String> out = new HashSet<>();
        Intent web = new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/"));
        web.addCategory(Intent.CATEGORY_BROWSABLE);
        for (ResolveInfo r : pm.queryIntentActivities(web, PackageManager.MATCH_ALL)) {
            String pkg = r.activityInfo.packageName;
            if (!"android".equals(pkg)) out.add(pkg);
        }
        return out;
    }

    /** The launcher and keyboards: holding those would lock the phone itself up. */
    static Set<String> neverHeld(Context ctx) {
        Set<String> out = new HashSet<>();
        PackageManager pm = ctx.getPackageManager();
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (ResolveInfo r : pm.queryIntentActivities(home, PackageManager.MATCH_ALL)) out.add(r.activityInfo.packageName);
        InputMethodManager imm = ctx.getSystemService(InputMethodManager.class);
        if (imm != null) for (InputMethodInfo m : imm.getInputMethodList()) out.add(m.getPackageName());
        return out;
    }

    static String labelOf(PackageManager pm, String pkg) {
        try {
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    /** Launchable apps not held yet, for the panel's add list. */
    static List<String[]> addable(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        Set<String> never = neverHeld(ctx);
        List<String[]> out = new ArrayList<>();
        Store store = Store.get(ctx);
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Set<String> seen = new HashSet<>();
        for (ResolveInfo r : pm.queryIntentActivities(launcher, PackageManager.MATCH_ALL)) {
            String pkg = r.activityInfo.packageName;
            if (!seen.add(pkg) || never.contains(pkg) || Policy.NEVER_HELD.contains(pkg)) continue;
            synchronized (store) {
                if (store.state.hold(pkg) != null) continue;
            }
            out.add(new String[] {pkg, String.valueOf(r.loadLabel(pm))});
        }
        out.sort((a, b) -> a[1].compareToIgnoreCase(b[1]));
        return out;
    }

    // --- our accessibility service --------------------------------------------------

    static String serviceId(Context ctx) {
        return new ComponentName(ctx, WallService.class).flattenToString();
    }

    static boolean serviceEnabled(Context ctx) {
        String list = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (list == null) return false;
        String mine = serviceId(ctx);
        String shortMine = new ComponentName(ctx, WallService.class).flattenToShortString();
        for (String s : list.split(":")) if (s.equals(mine) || s.equals(shortMine)) return true;
        return false;
    }

    static boolean canWriteSecure(Context ctx) {
        return ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED;
    }

    /** Puts our service back on the list, leaving any others as they are. False if we can't. */
    static boolean enableService(Context ctx) {
        if (!canWriteSecure(ctx)) return false;
        try {
            if (!serviceEnabled(ctx)) {
                String list = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                String next = (list == null || list.isEmpty()) ? serviceId(ctx) : list + ":" + serviceId(ctx);
                Settings.Secure.putString(ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next);
            }
            Settings.Secure.putInt(ctx.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            return true;
        } catch (SecurityException e) {
            return false;
        }
    }

    /** Off the list and straight back on, which is what makes Android bind it again. */
    static void rebindService(Context ctx) {
        if (!canWriteSecure(ctx)) return;
        try {
            String list = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            StringBuilder others = new StringBuilder();
            String mine = serviceId(ctx);
            String shortMine = new ComponentName(ctx, WallService.class).flattenToShortString();
            if (list != null) {
                for (String s : list.split(":")) {
                    if (s.isEmpty() || s.equals(mine) || s.equals(shortMine)) continue;
                    if (others.length() > 0) others.append(':');
                    others.append(s);
                }
            }
            Settings.Secure.putString(ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, others.toString());
            enableService(ctx);
        } catch (SecurityException ignored) {
        }
    }

    static void closeApp(Context ctx, String pkg) {
        ActivityManager am = ctx.getSystemService(ActivityManager.class);
        if (am != null) am.killBackgroundProcesses(pkg);
    }

    // --- health ------------------------------------------------------------------------

    static boolean overlayAllowed(Context ctx) {
        return Settings.canDrawOverlays(ctx);
    }

    static boolean adminActive(Context ctx) {
        DevicePolicyManager dpm = ctx.getSystemService(DevicePolicyManager.class);
        return dpm != null && dpm.isAdminActive(new ComponentName(ctx, AdminReceiver.class));
    }

    static boolean cameraGranted(Context ctx) {
        return ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    /** The whole picture, for the panel and the PC. `ok` is what the PC trusts before it lets the store stay. */
    static JSONObject health(Context ctx) throws JSONException {
        JSONObject o = new JSONObject();
        boolean enabled = serviceEnabled(ctx);
        boolean connected = WallService.live != null;
        boolean write = canWriteSecure(ctx);
        boolean overlay = overlayAllowed(ctx);
        boolean admin = adminActive(ctx);
        o.put("serviceEnabled", enabled);
        o.put("serviceConnected", connected);
        o.put("writeSecure", write);
        o.put("overlay", overlay);
        o.put("admin", admin);
        o.put("camera", cameraGranted(ctx));
        o.put("ok", enabled && connected && write && overlay && admin);
        return o;
    }
}
