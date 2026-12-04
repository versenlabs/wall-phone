package app.versenlab.thewall.phone;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.util.Base64;
import android.util.Log;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

/**
 * The Wall on the PC reaches the phone through this, with
 *   adb shell content call --uri content://app.versenlab.thewall.phone.sync --method pull
 * Only the adb shell's own uid gets in, so no app on the phone can use it. Payloads
 * are base64 JSON, which leaves nothing for the remote shell to mangle.
 */
public class SyncProvider extends ContentProvider {
    private static final int SHELL_UID = 2000;
    private static final String KEY = "json";

    @Override public Bundle call(String method, String arg, Bundle extras) {
        if (Binder.getCallingUid() != SHELL_UID) throw new SecurityException("adb shell only");
        Bundle out = new Bundle();
        try {
            Store store = Store.get(getContext());
            JSONObject reply;
            switch (method) {
                case "pull": {
                    JSONObject health = Phone.health(getContext());
                    synchronized (store) {
                        reply = Sync.pull(store.state, health, store.now(), BuildConfig.VERSION_CODE);
                    }
                    break;
                }
                case "push": {
                    JSONObject push = new JSONObject(new String(Base64.decode(arg, Base64.DEFAULT), StandardCharsets.UTF_8));
                    synchronized (store) {
                        Sync.applyPush(store.state, push, System.currentTimeMillis());
                        store.changed();
                    }
                    reply = new JSONObject().put("ok", true);
                    break;
                }
                default:
                    reply = BuildConfig.DEBUG ? debug(method, arg, store) : new JSONObject().put("ok", false).put("error", "unknown method");
            }
            out.putString(KEY, Base64.encodeToString(reply.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
        } catch (Exception e) {
            Log.e("WallSync", method + " failed", e);
            out.putString("error", String.valueOf(e.getMessage()));
        }
        return out;
    }

    /** Test hooks for the emulator run. javac drops the call in release, where DEBUG is a constant false. */
    private JSONObject debug(String method, String arg, Store store) throws Exception {
        switch (method) {
            case "debugState":
                synchronized (store) {
                    return store.state.toJson().put("now", store.now());
                }
            case "debugAdvance":
                store.advanceForTest(Long.parseLong(arg));
                store.changed();
                return new JSONObject().put("ok", true);
            case "debugPass":
                return new JSONObject().put("ok", GateActivity.passForTest());
            case "debugArm":
                synchronized (store) {
                    store.state.armed = true;
                    store.changed();
                }
                Phone.scan(getContext());
                return new JSONObject().put("ok", true);
            case "debugAddSite":
                synchronized (store) {
                    Policy.addSite(store.state, arg);
                    store.changed();
                }
                return new JSONObject().put("ok", true);
            case "debugHardLock":
                synchronized (store) {
                    Policy.setHardLock(store.state, true, store.now());
                    store.changed();
                }
                return new JSONObject().put("ok", true);
            default:
                return new JSONObject().put("ok", false).put("error", "unknown method");
        }
    }

    @Override public boolean onCreate() { return true; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
