package app.versenlab.thewall.phone;

/**
 * Settings access, ported from the desktop's disarmRequest / disarmStage: REQUEST
 * with a written reason, wait out the notice, then one hour in which a stare lifts
 * hard lock for ten minutes. Hard lock itself is never touched, so it re-arms by
 * itself when the window ends.
 */
final class Door {
    private Door() {}

    static final int CONFIRM_MINUTES = 60;
    static final int SETTINGS_MINUTES = 10;
    static final int MAX_REASON_CHARS = 20000;

    static String stage(State.Request r, long now) {
        if (r == null) return "none";
        if (now < r.ripeAt) return "pending";
        if (now < r.expiresAt) return "ready";
        return "expired";
    }

    static String request(State s, String reason, long now) {
        if (!Policy.hardLockActive(s, now)) return "hard lock isn't holding anything right now";
        if (stage(s.request, now).equals("pending") || stage(s.request, now).equals("ready")) return "a request is already in";
        String text = reason == null ? "" : reason.trim();
        if (text.isEmpty()) return "write the reason first";
        if (text.length() > MAX_REASON_CHARS) text = text.substring(0, MAX_REASON_CHARS);
        State.Request r = new State.Request();
        r.requestedAt = now;
        r.ripeAt = now + s.settings.disarmDelayHours * 3600000L;
        r.expiresAt = r.ripeAt + CONFIRM_MINUTES * 60000L;
        r.reason = text;
        s.request = r;
        return null;
    }

    /** Cancelling only tightens, so it's always allowed. */
    static void cancel(State s) {
        s.request = null;
    }

    /** Called by the gate after its stare; re-checks, since time passes during a stare. */
    static String confirm(State s, long now) {
        if (!stage(s.request, now).equals("ready")) return "the request isn't ready";
        s.request = null;
        s.settingsUntil = now + SETTINGS_MINUTES * 60000L;
        return null;
    }

    /** Back under the lock now, instead of waiting for the ten minutes to run out. */
    static void closeSettings(State s) {
        s.settingsUntil = 0;
    }
}
