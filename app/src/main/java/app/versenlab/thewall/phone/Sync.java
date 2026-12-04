package app.versenlab.thewall.phone;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * What crosses the USB cable. The rules live here so they can be tested without
 * a cable:
 *   - pcSites belongs to the PC and is replaced whole, so removing a site at the
 *     PC, behind its doors, reaches the phone.
 *   - Hard lock only moves one way: PC on turns the phone on, PC off never turns
 *     the phone off.
 *   - Windows and unlocks never cross: a door opening at the PC doesn't open the
 *     phone, and the reverse.
 *   - A backup is taken only by an install that has nothing, so uninstalling isn't
 *     a reset, and a stale backup can't overwrite a phone in use.
 */
final class Sync {
    private Sync() {}

    static JSONObject pull(State s, JSONObject health, long now, int versionCode) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("version", versionCode);
        o.put("fresh", s.isFresh());
        o.put("health", health);
        o.put("armed", s.armed);
        o.put("hardLockActive", Policy.hardLockActive(s, now));
        o.put("storeHeld", s.armed && s.hold("com.android.vending") != null);
        o.put("backup", s.toBackup());
        return o;
    }

    /** @param wallNow the wall clock, kept only to show "last synced" in the panel */
    static void applyPush(State s, JSONObject push, long wallNow) {
        JSONObject backup = push.optJSONObject("backup");
        if (backup != null && s.isFresh()) {
            s.applyBackup(backup);
            s.rebaseline = true; // the new install's app list isn't "new apps"
        }
        if (push.has("pcSites")) s.pcSites = State.sitesFromJson(push.optJSONArray("pcSites"));
        if (push.optBoolean("hardLock", false)) s.settings.hardLock = true;
        s.lastPcSyncWall = wallNow;
    }
}
