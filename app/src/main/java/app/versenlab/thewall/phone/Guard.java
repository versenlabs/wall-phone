package app.versenlab.thewall.phone;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Which Settings screens could switch the Wall off. Matching words like "Force
 * stop" would depend on the phone's language, so this goes by structure instead:
 * a Settings screen is guarded when The Wall is its SUBJECT, shown as the page
 * title or in the header naming the app. A list row that merely says "The Wall"
 * (the Accessibility list, the Apps list) isn't guarded, so those lists still work.
 *
 * Android 14's App info is a Compose page with no view ids, so there the subject is
 * read as: the app's name on the same screen as a Force stop button. Only an app's
 * own page has that button, and its text comes from the Settings app's own strings,
 * which keeps this independent of the phone's language.
 */
final class Guard {
    private Guard() {}

    static final Set<String> SETTINGS_PACKAGES = new HashSet<>(Arrays.asList(
            "com.android.settings",
            "com.google.android.settings.intelligence"));

    /** Views that name the app a Settings page is about. */
    private static final String[] HEADER_IDS = {
            "entity_header_title", // App info
            "admin_name",          // device admin details
            "app_detail_title",
            "app_name",
    };

    /** @param viewId a node's view id, with or without its package prefix; may be null */
    static boolean namesSubject(String viewId, CharSequence text, String label) {
        if (viewId == null || text == null || !label.contentEquals(text)) return false;
        String id = viewId.substring(viewId.lastIndexOf('/') + 1);
        for (String header : HEADER_IDS) if (header.equals(id)) return true;
        return false;
    }

    /** What's on one screen, gathered while walking its nodes. */
    static final class Screen {
        private final String label;
        private final Set<String> stopWords;
        private boolean name, stop, header;

        Screen(String label, Set<String> stopWords) {
            this.label = label;
            this.stopWords = stopWords;
        }

        void see(String viewId, CharSequence text) {
            if (text == null) return;
            if (namesSubject(viewId, text, label)) header = true;
            if (label.contentEquals(text)) name = true;
            if (stopWords.contains(text.toString())) stop = true;
        }

        boolean isAboutTheWall() {
            return header || (name && stop);
        }
    }

    /** The accessibility event's own text is the screen's title on a Settings sub-page. */
    static boolean titleIs(CharSequence title, String label) {
        return title != null && label.contentEquals(title);
    }
}
