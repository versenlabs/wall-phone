package app.versenlab.thewall.phone;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Hostnames: what a site entry may be, and what a browser's address bar is showing. */
final class SiteMatch {
    private SiteMatch() {}

    private static final Pattern HOST = Pattern.compile("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$");

    /**
     * The address-bar view of each browser whose bar we can read. A browser not
     * listed here is still held as a whole app; only the per-site check needs this.
     */
    static final Map<String, String> URL_BARS = new HashMap<>();
    static {
        URL_BARS.put("com.android.chrome", "url_bar");
        URL_BARS.put("com.chrome.beta", "url_bar");
        URL_BARS.put("com.chrome.dev", "url_bar");
        URL_BARS.put("com.brave.browser", "url_bar");
        URL_BARS.put("com.brave.browser_beta", "url_bar");
        URL_BARS.put("com.brave.browser_nightly", "url_bar");
        URL_BARS.put("com.microsoft.emmx", "url_bar");
        URL_BARS.put("com.vivaldi.browser", "url_bar");
        URL_BARS.put("org.mozilla.firefox", "mozac_browser_toolbar_url_view");
        URL_BARS.put("org.mozilla.fenix", "mozac_browser_toolbar_url_view");
        URL_BARS.put("org.mozilla.focus", "mozac_browser_toolbar_url_view");
        URL_BARS.put("org.chromium.webview_shell", "url_field"); // the emulator's browser, for tests
    }

    /** A clean lowercase hostname from whatever was typed or shown, or null. */
    static String normalize(String text) {
        if (text == null) return null;
        String s = text.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty() || s.contains(" ")) return null; // a search, not an address
        int scheme = s.indexOf("://");
        if (scheme >= 0) s = s.substring(scheme + 3);
        for (char stop : new char[] {'/', '?', '#'}) {
            int at = s.indexOf(stop);
            if (at >= 0) s = s.substring(0, at);
        }
        int user = s.lastIndexOf('@');
        if (user >= 0) s = s.substring(user + 1);
        int port = s.indexOf(':');
        if (port >= 0) s = s.substring(0, port);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        if (s.startsWith("www.")) s = s.substring(4);
        return s.length() <= 253 && HOST.matcher(s).matches() ? s : null;
    }

    /** host is the entry itself or any subdomain of it, so m.youtube.com hits youtube.com. */
    static boolean covers(String entry, String host) {
        return host.equals(entry) || host.endsWith("." + entry);
    }
}
