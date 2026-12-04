package app.versenlab.thewall.phone;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Everything the app remembers, as one JSON file. The shape follows the desktop's
 * state.json where it can: null overrides inherit the global setting, and the
 * settings door is the same request/ripe/expire triple.
 *
 * Every time here is on the TrustedClock, not the wall clock.
 */
final class State {
    static final class Hold {
        String pkg;
        String label;
        String source;         // store | browser | new | user
        Integer stareSeconds;  // null = the global setting
        Integer unlockMinutes; // null = the global setting

        Hold(String pkg, String label, String source) {
            this.pkg = pkg;
            this.label = label;
            this.source = source;
        }
    }

    static final class Site {
        String host;
        Integer stareSeconds;
        Integer unlockMinutes;

        Site(String host, Integer stareSeconds, Integer unlockMinutes) {
            this.host = host;
            this.stareSeconds = stareSeconds;
            this.unlockMinutes = unlockMinutes;
        }
    }

    static final class Request {
        long requestedAt;
        long ripeAt;
        long expiresAt;
        String reason;
    }

    static final class Settings {
        int requiredSeconds = 60;
        int unlockMinutes = 10;
        int disarmSeconds = 60;
        int disarmDelayHours = 24;
        boolean hardLock = false;
        // detection tuning, same names and defaults as the desktop gate
        double sens = 0.4;
        double recover = 4.0;
        double softGrace = 2.0;
        double ready = 1.5;
        double shake = 0.6;
        boolean hard = false;
        String backgroundMode = "auto";
    }

    boolean armed = false;
    boolean rebaseline = false;                       // after a restore: the next scan learns the app list without holding it
    List<Hold> holds = new ArrayList<>();
    List<Site> ownSites = new ArrayList<>();
    List<Site> pcSites = new ArrayList<>();           // replaced whole by the PC, never edited here
    Map<String, Long> unlocks = new HashMap<>();      // "app:<pkg>" or "site:<host>" -> trusted expiry
    Set<String> known = new LinkedHashSet<>();        // installed packages seen so far
    Set<String> released = new LinkedHashSet<>();     // auto-held packages the user let go; not re-held
    Settings settings = new Settings();
    long settingsUntil = 0;
    Request request = null;
    long lastPcSyncWall = 0;                          // wall clock, only ever shown to the user
    // the trusted clock's stored reading
    long clockTrusted = 0;
    long clockElapsedAt = 0;
    int clockBoot = -1;

    Hold hold(String pkg) {
        for (Hold h : holds) if (h.pkg.equals(pkg)) return h;
        return null;
    }

    /** Never armed and nothing kept: a new install, or one that lost its data. */
    boolean isFresh() {
        return !armed && holds.isEmpty() && ownSites.isEmpty() && !settings.hardLock;
    }

    // --- JSON ------------------------------------------------------------------

    JSONObject toJson() throws JSONException {
        JSONObject o = toBackup();
        o.put("rebaseline", rebaseline);
        o.put("pcSites", sitesToJson(pcSites));
        JSONObject u = new JSONObject();
        for (Map.Entry<String, Long> e : unlocks.entrySet()) u.put(e.getKey(), e.getValue().longValue());
        o.put("unlocks", u);
        o.put("known", new JSONArray(known));
        o.put("settingsUntil", settingsUntil);
        if (request != null) {
            JSONObject r = new JSONObject();
            r.put("requestedAt", request.requestedAt);
            r.put("ripeAt", request.ripeAt);
            r.put("expiresAt", request.expiresAt);
            r.put("reason", request.reason == null ? "" : request.reason);
            o.put("request", r);
        }
        o.put("lastPcSyncWall", lastPcSyncWall);
        o.put("clockTrusted", clockTrusted);
        o.put("clockElapsedAt", clockElapsedAt);
        o.put("clockBoot", clockBoot);
        return o;
    }

    /** What the PC keeps for us: choices, not moments. No windows, no clock, no door in progress. */
    JSONObject toBackup() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("armed", armed);
        JSONArray hs = new JSONArray();
        for (Hold h : holds) {
            JSONObject j = new JSONObject();
            j.put("pkg", h.pkg);
            j.put("label", h.label);
            j.put("source", h.source);
            if (h.stareSeconds != null) j.put("stareSeconds", h.stareSeconds.intValue());
            if (h.unlockMinutes != null) j.put("unlockMinutes", h.unlockMinutes.intValue());
            hs.put(j);
        }
        o.put("holds", hs);
        o.put("ownSites", sitesToJson(ownSites));
        o.put("released", new JSONArray(released));
        JSONObject s = new JSONObject();
        s.put("requiredSeconds", settings.requiredSeconds);
        s.put("unlockMinutes", settings.unlockMinutes);
        s.put("disarmSeconds", settings.disarmSeconds);
        s.put("disarmDelayHours", settings.disarmDelayHours);
        s.put("hardLock", settings.hardLock);
        s.put("sens", settings.sens);
        s.put("recover", settings.recover);
        s.put("softGrace", settings.softGrace);
        s.put("ready", settings.ready);
        s.put("shake", settings.shake);
        s.put("hard", settings.hard);
        s.put("backgroundMode", settings.backgroundMode);
        o.put("settings", s);
        return o;
    }

    /** Junk falls back to defaults field by field; an unreadable field never eases anything. */
    static State fromJson(JSONObject o) {
        State st = new State();
        st.applyBackup(o);
        st.rebaseline = o.optBoolean("rebaseline", false);
        st.pcSites = sitesFromJson(o.optJSONArray("pcSites"));
        JSONObject u = o.optJSONObject("unlocks");
        if (u != null) {
            for (Iterator<String> it = u.keys(); it.hasNext(); ) {
                String k = it.next();
                long v = u.optLong(k, 0);
                if (v > 0) st.unlocks.put(k, v);
            }
        }
        JSONArray kn = o.optJSONArray("known");
        if (kn != null) for (int i = 0; i < kn.length(); i++) st.known.add(kn.optString(i));
        st.settingsUntil = o.optLong("settingsUntil", 0);
        JSONObject r = o.optJSONObject("request");
        if (r != null) {
            Request q = new Request();
            q.requestedAt = r.optLong("requestedAt", 0);
            q.ripeAt = r.optLong("ripeAt", 0);
            q.expiresAt = r.optLong("expiresAt", 0);
            q.reason = r.optString("reason", "");
            // whole and in order, or no request at all: never one that ripens early
            if (q.requestedAt > 0 && q.ripeAt >= q.requestedAt && q.expiresAt > q.ripeAt) st.request = q;
        }
        st.lastPcSyncWall = o.optLong("lastPcSyncWall", 0);
        st.clockTrusted = o.optLong("clockTrusted", 0);
        st.clockElapsedAt = o.optLong("clockElapsedAt", 0);
        st.clockBoot = o.optInt("clockBoot", -1);
        return st;
    }

    /** The choices half of fromJson, used also when the PC restores a lost install. */
    void applyBackup(JSONObject o) {
        armed = o.optBoolean("armed", false);
        holds = new ArrayList<>();
        JSONArray hs = o.optJSONArray("holds");
        if (hs != null) {
            for (int i = 0; i < hs.length(); i++) {
                JSONObject j = hs.optJSONObject(i);
                if (j == null) continue;
                String pkg = j.optString("pkg", "");
                if (pkg.isEmpty() || hold(pkg) != null) continue;
                Hold h = new Hold(pkg, j.optString("label", pkg), j.optString("source", "user"));
                h.stareSeconds = positive(j, "stareSeconds");
                h.unlockMinutes = positive(j, "unlockMinutes");
                holds.add(h);
            }
        }
        ownSites = sitesFromJson(o.optJSONArray("ownSites"));
        released = new LinkedHashSet<>();
        JSONArray rel = o.optJSONArray("released");
        if (rel != null) for (int i = 0; i < rel.length(); i++) released.add(rel.optString(i));
        settings = new Settings();
        JSONObject s = o.optJSONObject("settings");
        if (s != null) {
            settings.requiredSeconds = clamp(s.optInt("requiredSeconds", settings.requiredSeconds), 5, 600);
            settings.unlockMinutes = clamp(s.optInt("unlockMinutes", settings.unlockMinutes), 1, 240);
            settings.disarmSeconds = clamp(s.optInt("disarmSeconds", settings.disarmSeconds), 5, 600);
            settings.disarmDelayHours = clamp(s.optInt("disarmDelayHours", settings.disarmDelayHours), 1, 168);
            settings.hardLock = s.optBoolean("hardLock", false);
            settings.sens = s.optDouble("sens", settings.sens);
            settings.recover = s.optDouble("recover", settings.recover);
            settings.softGrace = s.optDouble("softGrace", settings.softGrace);
            settings.ready = s.optDouble("ready", settings.ready);
            settings.shake = s.optDouble("shake", settings.shake);
            settings.hard = s.optBoolean("hard", false);
            String mode = s.optString("backgroundMode", "auto");
            settings.backgroundMode = mode.equals("light") || mode.equals("dark") ? mode : "auto";
        }
    }

    static JSONArray sitesToJson(List<Site> sites) throws JSONException {
        JSONArray a = new JSONArray();
        for (Site s : sites) {
            JSONObject j = new JSONObject();
            j.put("host", s.host);
            if (s.stareSeconds != null) j.put("stareSeconds", s.stareSeconds.intValue());
            if (s.unlockMinutes != null) j.put("unlockMinutes", s.unlockMinutes.intValue());
            a.put(j);
        }
        return a;
    }

    static List<Site> sitesFromJson(JSONArray a) {
        List<Site> out = new ArrayList<>();
        if (a == null) return out;
        Set<String> seen = new LinkedHashSet<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject j = a.optJSONObject(i);
            if (j == null) continue;
            String host = SiteMatch.normalize(j.optString("host", ""));
            if (host == null || !seen.add(host)) continue;
            out.add(new Site(host, positive(j, "stareSeconds"), positive(j, "unlockMinutes")));
        }
        return out;
    }

    private static Integer positive(JSONObject j, String key) {
        int v = j.optInt(key, 0);
        return v > 0 ? v : null;
    }

    static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
