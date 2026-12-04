package app.versenlab.thewall.phone;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The decisions, with no Android in them: what a package or host gets right now,
 * and which edits hard lock refuses. Same rule as the desktop: tightening always
 * goes through, loosening is refused while hard lock is active. Every mutator
 * returns null on success or a sentence saying why not.
 */
final class Policy {
    private Policy() {}

    static final String STORE = "com.android.vending";

    /** Held from the moment the app is armed. Each may be let go like any hold. */
    static final Set<String> ALWAYS_HELD = new HashSet<>(Arrays.asList(
            STORE,
            "com.google.android.packageinstaller",
            "com.android.packageinstaller"));

    /** Holding these could lock the phone itself up. Launcher and keyboards join at runtime. */
    static final Set<String> NEVER_HELD = new HashSet<>(Arrays.asList(
            BuildConfig.APPLICATION_ID,
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.phone",
            "com.android.dialer",
            "com.google.android.dialer",
            "com.android.server.telecom",
            "com.android.emergency",
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller"));

    /** A stare that would open something: an app, a site, or the settings door. */
    static final class Gate {
        final String kind;  // app | site | settings
        final String id;    // package, host, or "" for settings
        final String label;
        final int stareSeconds;
        final int unlockMinutes;

        Gate(String kind, String id, String label, int stareSeconds, int unlockMinutes) {
            this.kind = kind;
            this.id = id;
            this.label = label;
            this.stareSeconds = stareSeconds;
            this.unlockMinutes = unlockMinutes;
        }

        String key() {
            return kind + ":" + id;
        }
    }

    // --- what's allowed right now -----------------------------------------------

    static Gate appGate(State s, String pkg, long now) {
        if (!s.armed || pkg == null) return null;
        State.Hold h = s.hold(pkg);
        if (h == null || open(s, "app:" + pkg, now)) return null;
        return new Gate("app", pkg, h.label,
                h.stareSeconds != null ? h.stareSeconds : s.settings.requiredSeconds,
                h.unlockMinutes != null ? h.unlockMinutes : s.settings.unlockMinutes);
    }

    static Gate siteGate(State s, String host, long now) {
        if (!s.armed || host == null) return null;
        State.Site hit = siteFor(s, host);
        if (hit == null || open(s, "site:" + hit.host, now)) return null;
        return new Gate("site", hit.host, hit.host,
                hit.stareSeconds != null ? hit.stareSeconds : s.settings.requiredSeconds,
                hit.unlockMinutes != null ? hit.unlockMinutes : s.settings.unlockMinutes);
    }

    /** The narrowest matching entry, so a subdomain's own times beat the parent's. */
    static State.Site siteFor(State s, String host) {
        State.Site best = null;
        for (State.Site c : allSites(s)) {
            if (SiteMatch.covers(c.host, host) && (best == null || c.host.length() > best.host.length())) best = c;
        }
        return best;
    }

    /** PC sites first, so an entry on both lists takes the PC's times. */
    static List<State.Site> allSites(State s) {
        List<State.Site> out = new ArrayList<>(s.pcSites);
        for (State.Site own : s.ownSites) {
            boolean dup = false;
            for (State.Site pc : s.pcSites) if (pc.host.equals(own.host)) { dup = true; break; }
            if (!dup) out.add(own);
        }
        return out;
    }

    static boolean open(State s, String key, long now) {
        Long until = s.unlocks.get(key);
        return until != null && until > now;
    }

    static void grant(State s, Gate g, long now) {
        s.unlocks.put(g.key(), now + g.unlockMinutes * 60000L);
    }

    /** Ends a window early. Always allowed: it only tightens. */
    static void closeWindow(State s, String key) {
        s.unlocks.remove(key);
    }

    /** Drops what ran out. Returns the unlock keys that ended, so their apps can be closed. */
    static List<String> prune(State s, long now) {
        List<String> ended = new ArrayList<>();
        for (Iterator<Map.Entry<String, Long>> it = s.unlocks.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Long> e = it.next();
            if (e.getValue() <= now) {
                ended.add(e.getKey());
                it.remove();
            }
        }
        if (s.settingsUntil != 0 && s.settingsUntil <= now) s.settingsUntil = 0;
        if (s.request != null && Door.stage(s.request, now).equals("expired")) s.request = null;
        return ended;
    }

    // --- hard lock --------------------------------------------------------------

    /** Measures the configured holds, not what's open right now, so an open window never reads as unlocked. */
    static boolean hardLockActive(State s, long now) {
        boolean something = !s.holds.isEmpty() || !allSites(s).isEmpty();
        return s.settings.hardLock && s.armed && something && now >= s.settingsUntil;
    }

    private static final String FROZEN = "hard lock is on: this needs the settings door";

    // --- edits ------------------------------------------------------------------

    static String addHold(State s, String pkg, String label, String source, Collection<String> neverHeld) {
        if (pkg == null || pkg.isEmpty()) return "no app given";
        if (NEVER_HELD.contains(pkg) || (neverHeld != null && neverHeld.contains(pkg))) return "that app can't be held";
        s.released.remove(pkg);
        if (s.hold(pkg) == null) s.holds.add(new State.Hold(pkg, label == null ? pkg : label, source));
        return null;
    }

    static String removeHold(State s, String pkg, long now) {
        if (hardLockActive(s, now)) return FROZEN;
        State.Hold h = s.hold(pkg);
        if (h == null) return "that app isn't held";
        s.holds.remove(h);
        s.unlocks.remove("app:" + pkg);
        s.released.add(pkg);
        return null;
    }

    static String setHoldTimes(State s, String pkg, Integer stareSeconds, Integer unlockMinutes, long now) {
        if (hardLockActive(s, now)) return FROZEN;
        State.Hold h = s.hold(pkg);
        if (h == null) return "that app isn't held";
        h.stareSeconds = stareSeconds == null ? null : State.clamp(stareSeconds, 5, 600);
        h.unlockMinutes = unlockMinutes == null ? null : State.clamp(unlockMinutes, 1, 240);
        return null;
    }

    static String addSite(State s, String text) {
        String host = SiteMatch.normalize(text);
        if (host == null) return "that isn't a site";
        for (State.Site c : s.ownSites) if (c.host.equals(host)) return null;
        s.ownSites.add(new State.Site(host, null, null));
        return null;
    }

    static String removeSite(State s, String host, long now) {
        for (State.Site c : s.pcSites) {
            if (c.host.equals(host)) return "this site comes from the Wall on your PC: remove it there";
        }
        if (hardLockActive(s, now)) return FROZEN;
        for (State.Site c : s.ownSites) {
            if (c.host.equals(host)) {
                s.ownSites.remove(c);
                s.unlocks.remove("site:" + host);
                return null;
            }
        }
        return "that site isn't on the list";
    }

    /** Refused whole under hard lock. Junk fields are ignored, and numbers clamp. */
    static String setSettings(State s, JSONObject patch, long now) {
        if (hardLockActive(s, now)) return FROZEN;
        if (patch == null) return "nothing to change";
        State.Settings g = s.settings;
        g.requiredSeconds = State.clamp(patch.optInt("requiredSeconds", g.requiredSeconds), 5, 600);
        g.unlockMinutes = State.clamp(patch.optInt("unlockMinutes", g.unlockMinutes), 1, 240);
        g.disarmSeconds = State.clamp(patch.optInt("disarmSeconds", g.disarmSeconds), 5, 600);
        g.disarmDelayHours = State.clamp(patch.optInt("disarmDelayHours", g.disarmDelayHours), 1, 168);
        return null;
    }

    /** On is always allowed. Off is the permanent disarm, so it needs the settings window. */
    static String setHardLock(State s, boolean on, long now) {
        if (on) {
            s.settings.hardLock = true;
            return null;
        }
        if (hardLockActive(s, now)) return FROZEN;
        s.settings.hardLock = false;
        return null;
    }

    /**
     * Back to not holding: the guard and the watchdog stand down, so the service can be
     * switched off and the app uninstalled. Loosening, so hard lock refuses it. Under
     * hard lock the way here is the settings door. The holds are kept for next time.
     */
    static String stopHolding(State s, long now) {
        if (hardLockActive(s, now)) return FROZEN;
        s.armed = false;
        s.unlocks.clear();
        return null;
    }

    /** The lights setting is cosmetic and frozen with the rest; the gate ignores a refusal. */
    static String setBackgroundMode(State s, String mode, long now) {
        if (hardLockActive(s, now)) return FROZEN;
        s.settings.backgroundMode = mode.equals("light") || mode.equals("dark") ? mode : "auto";
        return null;
    }

    // --- the package list --------------------------------------------------------

    /**
     * Brings the holds up to date with what's installed, from the stored list of
     * known packages, so an install that happened while the service was down is
     * caught too. Pure: the Android side gathers the three collections.
     *
     * @param installed  every package on the phone
     * @param launchable those with a launcher entry (a background library isn't an app to hold)
     * @param browsers   those that can open an https:// link
     * @param labels     display names; a missing one falls back to the package
     * @return true if anything changed
     */
    static boolean scan(State s, Collection<String> installed, Collection<String> launchable,
                        Collection<String> browsers, Map<String, String> labels, Collection<String> neverHeld) {
        boolean changed = false;

        // Uninstalled: forgotten, so coming back counts as a new install, even one the user had released.
        for (Iterator<String> it = s.known.iterator(); it.hasNext(); ) {
            String pkg = it.next();
            if (!installed.contains(pkg)) {
                it.remove();
                s.released.remove(pkg);
                changed = true;
            }
        }

        boolean learnOnly = !s.armed || s.rebaseline;
        for (String pkg : installed) {
            if (s.known.add(pkg)) {
                changed = true;
                if (!learnOnly && launchable.contains(pkg)) {
                    if (addHold(s, pkg, labelOf(labels, pkg), "new", neverHeld) == null) changed = true;
                }
            }
        }
        if (s.rebaseline) {
            s.rebaseline = false;
            changed = true;
        }
        if (!s.armed) return changed;

        for (String pkg : browsers) changed |= autoHold(s, pkg, labels, "browser", neverHeld);
        for (String pkg : ALWAYS_HELD) {
            if (installed.contains(pkg)) changed |= autoHold(s, pkg, labels, "store", neverHeld);
        }
        // Held even while it's off the phone: the Wall on the PC may have uninstalled it,
        // and it has to already be held the moment it comes back.
        changed |= autoHold(s, STORE, labels, "store", neverHeld);
        return changed;
    }

    private static boolean autoHold(State s, String pkg, Map<String, String> labels, String source, Collection<String> neverHeld) {
        if (s.released.contains(pkg) || s.hold(pkg) != null) return false;
        return addHold(s, pkg, labelOf(labels, pkg), source, neverHeld) == null;
    }

    private static String labelOf(Map<String, String> labels, String pkg) {
        String label = labels == null ? null : labels.get(pkg);
        if (label != null && !label.isEmpty()) return label;
        return STORE.equals(pkg) ? "Play Store" : pkg; // the store may be off the phone, with no label to read
    }
}
