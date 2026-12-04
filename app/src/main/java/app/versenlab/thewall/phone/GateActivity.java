package app.versenlab.thewall.phone;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * The stare: the desktop's own gate page in a WebView, with window.wall answered
 * from here. This activity decides what a passed stare opens, from its intent; the
 * page only ever reports that the stare finished.
 */
public class GateActivity extends Activity {
    private static final String EXTRA_KIND = "kind";
    private static final String EXTRA_ID = "id";
    private static final int ASK_CAMERA = 1;

    private static volatile GateActivity live;

    private WebView web;
    private String kind = "";
    private String id = "";
    private boolean askingCamera = false;
    private boolean finished = false;

    static Intent intentFor(Context ctx, String kind, String id) {
        return new Intent(ctx, GateActivity.class)
                .putExtra(EXTRA_KIND, kind)
                .putExtra(EXTRA_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    /** Debug builds only: stands in for a face. */
    static boolean passForTest() {
        GateActivity g = live;
        if (!BuildConfig.DEBUG || g == null) return false;
        g.runOnUiThread(g::passed);
        return true;
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        web = new WebView(this);
        web.setBackgroundColor(0xff0a0a0c);
        setContentView(web);
        web.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setDomStorageEnabled(true);
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);
        web.addJavascriptInterface(new Bridge(), "WallNative");
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return LocalAssets.serve(GateActivity.this, r);
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return true; // this page goes nowhere
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(PermissionRequest request) {
                if (LocalAssets.ORIGIN.equals(request.getOrigin().toString().replaceAll("/$", ""))) {
                    request.grant(new String[] {PermissionRequest.RESOURCE_VIDEO_CAPTURE});
                } else {
                    request.deny();
                }
            }
        });
        readIntent(getIntent());
        start();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String oldKey = kind + ":" + id;
        readIntent(intent);
        if (!oldKey.equals(kind + ":" + id)) start();
    }

    private void readIntent(Intent i) {
        kind = String.valueOf(i.getStringExtra(EXTRA_KIND));
        id = i.getStringExtra(EXTRA_ID) == null ? "" : i.getStringExtra(EXTRA_ID);
    }

    private void start() {
        if (Phone.cameraGranted(this)) {
            load();
        } else {
            askingCamera = true;
            requestPermissions(new String[] {Manifest.permission.CAMERA}, ASK_CAMERA);
        }
    }

    private void load() {
        String purpose = "settings".equals(kind) ? "settings" : "unlock";
        web.loadUrl(LocalAssets.ORIGIN + "/ui/gate.html?site=" + Uri.encode(id) + "&purpose=" + purpose);
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        askingCamera = false;
        load(); // a refusal shows as "camera denied" on the gate itself
    }

    @Override protected void onResume() {
        super.onResume();
        live = this;
    }

    @Override protected void onPause() {
        super.onPause();
        if (live == this) live = null;
    }

    /** Leaving the gate ends the attempt: the camera stops, and the next one starts clean. */
    @Override protected void onStop() {
        super.onStop();
        if (!askingCamera && !isFinishing()) finish();
    }

    @Override public void onBackPressed() {
        notNow();
    }

    /** Home, not back: what's behind the gate is the app it was holding. */
    private void notNow() {
        if (finished) return;
        finished = true;
        startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
    }

    @Override protected void onDestroy() {
        if (web != null) {
            web.loadUrl("about:blank");
            web.destroy();
        }
        super.onDestroy();
    }

    private Policy.Gate gate() {
        Store store = Store.get(this);
        synchronized (store) {
            long now = store.now();
            State s = store.state;
            if ("app".equals(kind)) return Policy.appGate(s, id, now);
            if ("site".equals(kind)) return Policy.siteGate(s, id, now);
            return new Policy.Gate("settings", "", "settings", s.settings.disarmSeconds, Door.SETTINGS_MINUTES);
        }
    }

    /** The stare finished: grant what this gate was opened for, then go there. */
    private void passed() {
        if (finished) return;
        finished = true;
        Store store = Store.get(this);
        synchronized (store) {
            long now = store.now();
            if ("settings".equals(kind)) {
                Door.confirm(store.state, now);
            } else {
                Policy.Gate g = gate();
                if (g != null) Policy.grant(store.state, g, now);
            }
            store.changed();
        }
        if ("app".equals(kind)) {
            Intent open = getPackageManager().getLaunchIntentForPackage(id);
            if (open != null) startActivity(open);
        } else if ("settings".equals(kind)) {
            startActivity(new Intent(this, PanelActivity.class));
        }
        // a site: going home here would lose the page, so finishing returns to whatever's behind
        finish();
    }

    private final class Bridge {
        @JavascriptInterface public String call(String method, String arg) {
            try {
                switch (method) {
                    case "gateConfig":
                        return config().toString();
                    case "gateClose":
                        runOnUiThread(GateActivity.this::notNow);
                        return ok();
                    case "gateSuccess":
                    case "gateDoor":
                        runOnUiThread(GateActivity.this::passed);
                        return ok();
                    case "setSettings":
                        return setLights(arg);
                    default:
                        return "{\"ok\":false,\"error\":\"unknown call\"}";
                }
            } catch (JSONException e) {
                return "{\"ok\":false,\"error\":\"bad call\"}";
            }
        }

        private String ok() {
            return "{\"ok\":true}";
        }

        private String setLights(String arg) throws JSONException {
            String mode = new JSONObject(arg).optString("backgroundMode", "auto");
            Store store = Store.get(GateActivity.this);
            synchronized (store) {
                String err = Policy.setBackgroundMode(store.state, mode, store.now());
                if (err != null) return new JSONObject().put("ok", false).put("error", err).toString();
                store.changed();
            }
            return ok();
        }

        private JSONObject config() throws JSONException {
            Policy.Gate g = gate();
            Store store = Store.get(GateActivity.this);
            JSONObject c = new JSONObject();
            synchronized (store) {
                State.Settings s = store.state.settings;
                c.put("sens", s.sens);
                c.put("recover", s.recover);
                c.put("softGrace", s.softGrace);
                c.put("ready", s.ready);
                c.put("shake", s.shake);
                c.put("hard", s.hard);
                c.put("backgroundMode", s.backgroundMode);
            }
            c.put("settingsMinutes", Door.SETTINGS_MINUTES);
            if (g != null) {
                c.put("site", g.id);
                c.put("label", g.label);
                c.put("requiredSeconds", g.stareSeconds);
                c.put("unlockMinutes", g.unlockMinutes);
            }
            return new JSONObject().put("ok", true).put("config", c);
        }
    }
}
