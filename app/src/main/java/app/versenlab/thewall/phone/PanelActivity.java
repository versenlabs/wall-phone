package app.versenlab.thewall.phone;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;

/**
 * The control panel: a local page in the desktop's look. Every rule is in Policy
 * and Door, so a refusal here is the same refusal the page shows; the page's own
 * disabled buttons are only a courtesy.
 */
public class PanelActivity extends Activity {
    private WebView web;

    @SuppressLint("SetJavaScriptEnabled")
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        web = new WebView(this);
        web.setBackgroundColor(0xff0a0a0c);
        setContentView(web);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);
        web.addJavascriptInterface(new Bridge(), "WallNative");
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return LocalAssets.serve(PanelActivity.this, r);
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return true;
            }
        });
        web.loadUrl(LocalAssets.ORIGIN + "/phone/panel.html");
    }

    @Override protected void onResume() {
        super.onResume();
        web.evaluateJavascript("window.refresh && window.refresh()", null);
    }

    @Override protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }

    private final class Bridge {
        @JavascriptInterface public String call(String method, String arg) {
            try {
                return dispatch(method, arg == null ? "null" : arg).toString();
            } catch (Exception e) {
                return "{\"ok\":false,\"error\":\"that didn't work\"}";
            }
        }

        private JSONObject dispatch(String method, String rawArg) throws JSONException {
            JSONObject wrap = new JSONObject("{\"a\":" + rawArg + "}");
            String err = null;
            Store store = Store.get(PanelActivity.this);
            synchronized (store) {
                long now = store.now();
                State s = store.state;
                switch (method) {
                    case "getState":
                        break;
                    case "arm":
                        if (!Phone.health(PanelActivity.this).optBoolean("ok")) {
                            err = "the Wall on your PC has to set this phone up first";
                        } else {
                            s.armed = true;
                        }
                        break;
                    case "stopHolding":
                        err = Policy.stopHolding(s, now);
                        break;
                    case "addHold": {
                        String pkg = wrap.getString("a");
                        err = Policy.addHold(s, pkg, Phone.labelOf(getPackageManager(), pkg), "user", Phone.neverHeld(PanelActivity.this));
                        break;
                    }
                    case "removeHold":
                        err = Policy.removeHold(s, wrap.getString("a"), now);
                        break;
                    case "setHoldTimes": {
                        JSONObject a = wrap.getJSONObject("a");
                        int stare = a.optInt("stareSeconds", 0);
                        int minutes = a.optInt("unlockMinutes", 0);
                        err = Policy.setHoldTimes(s, a.getString("pkg"), stare > 0 ? stare : null, minutes > 0 ? minutes : null, now);
                        break;
                    }
                    case "addSite":
                        err = Policy.addSite(s, wrap.getString("a"));
                        break;
                    case "removeSite":
                        err = Policy.removeSite(s, wrap.getString("a"), now);
                        break;
                    case "setSettings":
                        err = Policy.setSettings(s, wrap.getJSONObject("a"), now);
                        break;
                    case "setHardLock":
                        err = Policy.setHardLock(s, wrap.getBoolean("a"), now);
                        break;
                    case "closeWindow":
                        Policy.closeWindow(s, wrap.getString("a"));
                        break;
                    case "request":
                        err = Door.request(s, wrap.getString("a"), now);
                        break;
                    case "cancelRequest":
                        Door.cancel(s);
                        break;
                    case "confirmRequest":
                        if (!Door.stage(s.request, now).equals("ready")) {
                            err = "the request isn't ready";
                        } else {
                            startActivity(GateActivity.intentFor(PanelActivity.this, "settings", ""));
                        }
                        break;
                    case "closeSettings":
                        Door.closeSettings(s);
                        break;
                    case "stare": {
                        JSONObject a = wrap.getJSONObject("a");
                        startActivity(GateActivity.intentFor(PanelActivity.this, a.getString("kind"), a.getString("id")));
                        break;
                    }
                    default:
                        err = "unknown call";
                }
                if (err != null) return new JSONObject().put("ok", false).put("error", err);
                if (!method.equals("getState")) store.changed();
            }
            if (method.equals("arm")) Phone.scan(PanelActivity.this);
            return new JSONObject().put("ok", true).put("state", payload());
        }
    }

    /** What the page draws from. Times go out as what's left, since the trusted clock means nothing outside. */
    private JSONObject payload() throws JSONException {
        JSONObject health = Phone.health(this);
        List<String[]> addable = Phone.addable(this);
        Store store = Store.get(this);
        synchronized (store) {
            long now = store.now();
            State s = store.state;
            JSONObject o = new JSONObject();
            o.put("armed", s.armed);
            o.put("health", health);
            o.put("hardLock", s.settings.hardLock);
            o.put("hardLockActive", Policy.hardLockActive(s, now));
            o.put("settingsMs", Math.max(0, s.settingsUntil - now));
            o.put("lastPcSyncWall", s.lastPcSyncWall);

            JSONObject g = new JSONObject();
            g.put("requiredSeconds", s.settings.requiredSeconds);
            g.put("unlockMinutes", s.settings.unlockMinutes);
            g.put("disarmSeconds", s.settings.disarmSeconds);
            g.put("disarmDelayHours", s.settings.disarmDelayHours);
            o.put("settings", g);

            JSONArray holds = new JSONArray();
            for (State.Hold h : s.holds) {
                JSONObject j = new JSONObject();
                j.put("pkg", h.pkg);
                j.put("label", h.label);
                j.put("source", h.source);
                j.put("stareSeconds", h.stareSeconds != null ? h.stareSeconds : s.settings.requiredSeconds);
                j.put("unlockMinutes", h.unlockMinutes != null ? h.unlockMinutes : s.settings.unlockMinutes);
                j.put("openMs", remaining(s, "app:" + h.pkg, now));
                holds.put(j);
            }
            o.put("holds", holds);

            JSONArray sites = new JSONArray();
            for (State.Site c : Policy.allSites(s)) {
                JSONObject j = new JSONObject();
                j.put("host", c.host);
                boolean fromPc = false;
                for (State.Site pc : s.pcSites) if (pc.host.equals(c.host)) fromPc = true;
                j.put("fromPc", fromPc);
                j.put("openMs", remaining(s, "site:" + c.host, now));
                sites.put(j);
            }
            o.put("sites", sites);

            JSONObject door = new JSONObject();
            door.put("stage", Door.stage(s.request, now));
            if (s.request != null) {
                door.put("ripeInMs", Math.max(0, s.request.ripeAt - now));
                door.put("expiresInMs", Math.max(0, s.request.expiresAt - now));
                door.put("reason", s.request.reason);
            }
            o.put("door", door);

            JSONArray add = new JSONArray();
            for (String[] a : addable) add.put(new JSONObject().put("pkg", a[0]).put("label", a[1]));
            o.put("addable", add);
            return o;
        }
    }

    private static long remaining(State s, String key, long now) {
        Long until = s.unlocks.get(key);
        return until == null ? 0 : Math.max(0, until - now);
    }
}
