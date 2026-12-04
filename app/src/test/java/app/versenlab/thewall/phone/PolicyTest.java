package app.versenlab.thewall.phone;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class PolicyTest {
    private static final long MIN = 60000L;
    private static final long HOUR = 60 * MIN;

    private static State armed(String... held) {
        State s = new State();
        s.armed = true;
        for (String pkg : held) Policy.addHold(s, pkg, pkg, "user", null);
        return s;
    }

    private static List<String> list(String... xs) {
        return Arrays.asList(xs);
    }

    // --- holds and windows ------------------------------------------------------

    @Test public void heldAppAsksForAStareUntilItsWindowIsEarned() {
        State s = armed("com.brave.browser");
        Policy.Gate g = Policy.appGate(s, "com.brave.browser", 1000);
        assertNotNull(g);
        assertEquals(60, g.stareSeconds);
        assertEquals(10, g.unlockMinutes);
        Policy.grant(s, g, 1000);
        assertNull(Policy.appGate(s, "com.brave.browser", 1000 + 10 * MIN - 1));
        assertNotNull("the window ends exactly on time", Policy.appGate(s, "com.brave.browser", 1000 + 10 * MIN));
    }

    @Test public void anAppThatIsNotHeldPassesAndNothingHoldsBeforeArming() {
        State s = armed("com.brave.browser");
        assertNull(Policy.appGate(s, "com.example.bank", 0));
        s.armed = false;
        assertNull(Policy.appGate(s, "com.brave.browser", 0));
    }

    @Test public void perHoldTimesBeatTheGlobalOnes() {
        State s = armed("a.b");
        s.hold("a.b").stareSeconds = 300;
        s.hold("a.b").unlockMinutes = 3;
        Policy.Gate g = Policy.appGate(s, "a.b", 0);
        assertEquals(300, g.stareSeconds);
        assertEquals(3, g.unlockMinutes);
    }

    @Test public void closingAWindowEarlyHoldsAgain() {
        State s = armed("a.b");
        Policy.grant(s, Policy.appGate(s, "a.b", 0), 0);
        Policy.closeWindow(s, "app:a.b");
        assertNotNull(Policy.appGate(s, "a.b", 1));
    }

    @Test public void pruneReportsWhatEndedSoItCanBeClosed() {
        State s = armed("a.b", "c.d");
        Policy.grant(s, Policy.appGate(s, "a.b", 0), 0);
        s.unlocks.put("app:c.d", 100 * MIN);
        assertEquals(list("app:a.b"), Policy.prune(s, 10 * MIN));
        assertTrue(s.unlocks.containsKey("app:c.d"));
        assertFalse(s.unlocks.containsKey("app:a.b"));
    }

    @Test public void thePhoneItselfCanNeverBeHeld() {
        State s = armed();
        assertNotNull(Policy.addHold(s, "com.android.systemui", "x", "user", null));
        assertNotNull(Policy.addHold(s, "com.android.settings", "x", "user", null));
        assertNotNull(Policy.addHold(s, BuildConfig.APPLICATION_ID, "x", "user", null));
        assertNotNull("the launcher comes in at runtime", Policy.addHold(s, "my.launcher", "x", "user", list("my.launcher")));
        assertTrue(s.holds.isEmpty());
    }

    // --- sites ------------------------------------------------------------------

    @Test public void normalizingHosts() {
        assertEquals("youtube.com", SiteMatch.normalize("https://www.YouTube.com/watch?v=1"));
        assertEquals("m.youtube.com", SiteMatch.normalize("m.youtube.com"));
        assertEquals("reddit.com", SiteMatch.normalize("  reddit.com/r/all "));
        assertEquals("a.example.org", SiteMatch.normalize("http://user@a.example.org:8080/x#y"));
        assertNull("a search isn't an address", SiteMatch.normalize("how to fix a bike"));
        assertNull(SiteMatch.normalize("localhost"));
        assertNull(SiteMatch.normalize(""));
        assertNull(SiteMatch.normalize(null));
        assertNull(SiteMatch.normalize("javascript:alert(1)"));
    }

    @Test public void aSiteCoversItsSubdomainsButNotLookalikes() {
        assertTrue(SiteMatch.covers("youtube.com", "youtube.com"));
        assertTrue(SiteMatch.covers("youtube.com", "music.youtube.com"));
        assertFalse(SiteMatch.covers("youtube.com", "notyoutube.com"));
        assertFalse(SiteMatch.covers("youtube.com", "youtube.com.evil.org"));
    }

    @Test public void walledSitesAskForTheirOwnStareInsideAnOpenBrowser() {
        State s = armed("com.brave.browser");
        Policy.addSite(s, "youtube.com");
        Policy.grant(s, Policy.appGate(s, "com.brave.browser", 0), 0);
        assertNull("the browser itself is open", Policy.appGate(s, "com.brave.browser", 1));
        Policy.Gate g = Policy.siteGate(s, "m.youtube.com", 1);
        assertNotNull(g);
        assertEquals("site:youtube.com", g.key());
        assertNull(Policy.siteGate(s, "wikipedia.org", 1));
        Policy.grant(s, g, 1);
        assertNull(Policy.siteGate(s, "youtube.com", 2));
    }

    @Test public void theNarrowestSiteEntryDecides() {
        State s = armed();
        s.ownSites.add(new State.Site("youtube.com", 20, null));
        s.ownSites.add(new State.Site("music.youtube.com", 90, null));
        assertEquals(90, Policy.siteGate(s, "music.youtube.com", 0).stareSeconds);
        assertEquals(20, Policy.siteGate(s, "www.youtube.com", 0).stareSeconds);
    }

    // --- hard lock --------------------------------------------------------------

    private static State locked() {
        State s = armed("a.b");
        Policy.setHardLock(s, true, 0);
        return s;
    }

    @Test public void hardLockRefusesEveryLoosening() throws Exception {
        State s = locked();
        Policy.addSite(s, "youtube.com");
        assertNotNull(Policy.removeHold(s, "a.b", 0));
        assertNotNull(Policy.removeSite(s, "youtube.com", 0));
        assertNotNull(Policy.setSettings(s, new JSONObject("{\"requiredSeconds\":5}"), 0));
        assertNotNull(Policy.setHoldTimes(s, "a.b", 5, 240, 0));
        assertNotNull(Policy.setHardLock(s, false, 0));
        assertTrue(s.settings.hardLock);
        assertEquals(60, s.settings.requiredSeconds);
    }

    @Test public void stoppingWorksOnlyWithoutHardLockAndKeepsTheHolds() {
        State s = armed("a.b");
        assertNull(Policy.stopHolding(s, 0));
        assertFalse(s.armed);
        assertNotNull("kept for next time", s.hold("a.b"));
        assertNull("nothing holds now", Policy.appGate(s, "a.b", 0));
        assertFalse("not a blank install: a PC backup mustn't overwrite it", s.isFresh());

        State locked = locked();
        assertNotNull(Policy.stopHolding(locked, 0));
        assertTrue(locked.armed);
        locked.settingsUntil = 100;
        assertNull("the settings door is the way through", Policy.stopHolding(locked, 50));
        assertFalse(locked.armed);
    }

    @Test public void hardLockStillAllowsTighteningAndAccess() {
        State s = locked();
        assertNull(Policy.addHold(s, "c.d", "c", "user", null));
        assertNull(Policy.addSite(s, "reddit.com"));
        assertNull(Policy.setHardLock(s, true, 0));
        Policy.Gate g = Policy.appGate(s, "a.b", 0);
        Policy.grant(s, g, 0);
        assertNull("a stare still opens a held app", Policy.appGate(s, "a.b", 1));
        Policy.closeWindow(s, "app:a.b");
    }

    @Test public void anOpenWindowDoesNotReadAsUnlocked() {
        State s = locked();
        Policy.grant(s, Policy.appGate(s, "a.b", 0), 0);
        assertTrue(Policy.hardLockActive(s, 1));
    }

    @Test public void hardLockWithNothingHeldHoldsNothing() {
        State s = armed();
        Policy.setHardLock(s, true, 0);
        assertFalse(Policy.hardLockActive(s, 0));
    }

    @Test public void pcSitesCountAsSomethingHeldAndCantBeRemovedHere() {
        State s = armed();
        Policy.setHardLock(s, true, 0);
        s.pcSites.add(new State.Site("youtube.com", null, null));
        assertTrue(Policy.hardLockActive(s, 0));
        s.settingsUntil = 100;
        assertFalse("even the settings window can't", Policy.hardLockActive(s, 50));
        assertNotNull(Policy.removeSite(s, "youtube.com", 50));
    }

    @Test public void settingsClampAndIgnoreJunk() throws Exception {
        State s = armed();
        Policy.setSettings(s, new JSONObject("{\"requiredSeconds\":1,\"unlockMinutes\":99999,\"disarmDelayHours\":\"x\"}"), 0);
        assertEquals(5, s.settings.requiredSeconds);
        assertEquals(240, s.settings.unlockMinutes);
        assertEquals(24, s.settings.disarmDelayHours);
    }

    // --- the settings door --------------------------------------------------------

    @Test public void theDoorTakesAReasonThenNoticeThenAStare() {
        State s = locked();
        assertNotNull("not without a reason", Door.request(s, "  ", 0));
        assertNull(Door.request(s, "selling the phone", 1000));
        assertNotNull("one at a time", Door.request(s, "again", 1001));
        assertEquals("pending", Door.stage(s.request, 1000 + 24 * HOUR - 1));
        assertNotNull("not before the notice is up", Door.confirm(s, 1000 + 24 * HOUR - 1));
        assertEquals("ready", Door.stage(s.request, 1000 + 24 * HOUR));
        assertNull(Door.confirm(s, 1000 + 24 * HOUR));
        long t = 1000 + 24 * HOUR;
        assertFalse("the lock is lifted", Policy.hardLockActive(s, t));
        assertNull(s.request);
        assertNull(Policy.removeHold(s, "a.b", t));
        assertTrue("hard lock itself was never touched", s.settings.hardLock);
    }

    @Test public void theSettingsWindowReArmsByItself() {
        State s = locked();
        Door.request(s, "why", 0);
        Door.confirm(s, 24 * HOUR);
        long end = 24 * HOUR + 10 * MIN;
        assertFalse(Policy.hardLockActive(s, end - 1));
        assertTrue(Policy.hardLockActive(s, end));
        Policy.prune(s, end);
        assertEquals(0, s.settingsUntil);
    }

    @Test public void aRequestLeftAloneExpires() {
        State s = locked();
        Door.request(s, "why", 0);
        long late = 24 * HOUR + 60 * MIN;
        assertEquals("expired", Door.stage(s.request, late));
        assertNotNull(Door.confirm(s, late));
        Policy.prune(s, late);
        assertNull(s.request);
    }

    @Test public void cancellingAlwaysWorks() {
        State s = locked();
        Door.request(s, "why", 0);
        Door.cancel(s);
        assertNull(s.request);
    }

    @Test public void noRequestWithoutALockToLift() {
        assertNotNull(Door.request(armed("a.b"), "why", 0));
    }

    // --- the clock ----------------------------------------------------------------

    @Test public void theClockOnlyCountsTimeThePhoneWasOn() {
        TrustedClock c = new TrustedClock(1000, 500, 7);
        assertEquals(1100, c.now(600, 7));
        assertEquals("a reboot adds nothing", 1100, c.now(50, 8));
        assertEquals(1150, c.now(100, 8));
        assertEquals("a new boot with a long uptime adds nothing either", 1150, c.now(99999, 9));
    }

    // --- scanning -----------------------------------------------------------------

    private static final Map<String, String> LABELS = new HashMap<>();
    static {
        LABELS.put("com.brave.browser", "Brave");
        LABELS.put("com.android.vending", "Play Store");
    }

    private static boolean scan(State s, List<String> installed, List<String> launchable, List<String> browsers) {
        return Policy.scan(s, installed, launchable, browsers, LABELS, Collections.emptyList());
    }

    @Test public void beforeArmingTheScanOnlyLearns() {
        State s = new State();
        scan(s, list("com.brave.browser", "com.android.vending"), list("com.brave.browser"), list("com.brave.browser"));
        assertTrue(s.holds.isEmpty());
        assertEquals(2, s.known.size());
    }

    @Test public void armingHoldsTheStoreAndEveryBrowserButNotOtherApps() {
        State s = new State();
        List<String> installed = list("com.brave.browser", "com.android.vending", "com.example.bank");
        scan(s, installed, installed, list("com.brave.browser"));
        s.armed = true;
        scan(s, installed, installed, list("com.brave.browser"));
        assertEquals("browser", s.hold("com.brave.browser").source);
        assertEquals("Brave", s.hold("com.brave.browser").label);
        assertEquals("store", s.hold("com.android.vending").source);
        assertNull("Bank was here before arming", s.hold("com.example.bank"));
    }

    @Test public void theStoreIsHeldEvenWhileThePcHasItOffThePhone() {
        State s = armed();
        scan(s, list("a.b"), list("a.b"), list());
        assertEquals("store", s.hold(Policy.STORE).source);
        assertEquals("Play Store", s.hold(Policy.STORE).label);
        assertNotNull("so it's held the moment it comes back", Policy.appGate(s, Policy.STORE, 0));
    }

    @Test public void anAppInstalledAfterArmingLandsHeldEvenIfTheServiceMissedIt() {
        State s = armed();
        scan(s, list("x.y"), list("x.y"), list());
        assertNotNull("not new: nothing was known yet, but armed means it's new", s.hold("x.y"));
        scan(s, list("x.y", "new.app"), list("x.y", "new.app"), list());
        assertEquals("new", s.hold("new.app").source);
        scan(s, list("x.y", "new.app", "some.library"), list("x.y", "new.app"), list());
        assertNull("no launcher entry, not an app to hold", s.hold("some.library"));
    }

    @Test public void aReleasedAppStaysReleasedUntilItIsReinstalled() {
        State s = armed();
        scan(s, list("com.brave.browser"), list("com.brave.browser"), list("com.brave.browser"));
        assertNull(Policy.removeHold(s, "com.brave.browser", 0));
        scan(s, list("com.brave.browser"), list("com.brave.browser"), list("com.brave.browser"));
        assertNull("the scan respects the release", s.hold("com.brave.browser"));
        scan(s, list(), list(), list());
        scan(s, list("com.brave.browser"), list("com.brave.browser"), list("com.brave.browser"));
        assertNotNull("reinstalling counts as new", s.hold("com.brave.browser"));
    }

    @Test public void uninstallingAHeldAppKeepsItHeldForWhenItReturns() {
        State s = armed("com.brave.browser");
        scan(s, list(), list(), list());
        assertNotNull(s.hold("com.brave.browser"));
    }

    @Test public void theScanCanNeverHoldTheLauncher() {
        State s = armed();
        Policy.scan(s, list("my.launcher"), list("my.launcher"), list("my.launcher"), LABELS, list("my.launcher"));
        assertNull(s.hold("my.launcher"));
    }

    // --- USB sync -----------------------------------------------------------------

    private static JSONObject sites(String... hosts) throws Exception {
        JSONArray a = new JSONArray();
        for (String h : hosts) a.put(new JSONObject().put("host", h));
        return new JSONObject().put("pcSites", a);
    }

    @Test public void pcSitesAreReplacedWholeAndOwnSitesAreLeftAlone() throws Exception {
        State s = armed();
        Policy.addSite(s, "own.example.org");
        Sync.applyPush(s, sites("youtube.com", "reddit.com"), 5);
        assertEquals(2, s.pcSites.size());
        Sync.applyPush(s, sites("reddit.com"), 6);
        assertEquals(1, s.pcSites.size());
        assertNull(Policy.siteGate(s, "youtube.com", 0));
        assertNotNull(Policy.siteGate(s, "reddit.com", 0));
        assertNotNull(Policy.siteGate(s, "own.example.org", 0));
        assertEquals(6, s.lastPcSyncWall);
    }

    @Test public void hardLockCrossesTheCableOneWayOnly() throws Exception {
        State s = armed("a.b");
        Sync.applyPush(s, new JSONObject().put("hardLock", false), 0);
        assertFalse(s.settings.hardLock);
        Sync.applyPush(s, new JSONObject().put("hardLock", true), 0);
        assertTrue(s.settings.hardLock);
        Sync.applyPush(s, new JSONObject().put("hardLock", false), 0);
        assertTrue("PC off never turns the phone off", s.settings.hardLock);
    }

    @Test public void windowsNeverCrossTheCable() throws Exception {
        State s = armed("a.b");
        Sync.applyPush(s, new JSONObject().put("unlocks", new JSONObject().put("app:a.b", 999999L)), 0);
        assertNotNull(Policy.appGate(s, "a.b", 0));
        JSONObject pulled = Sync.pull(s, new JSONObject(), 0, 1);
        assertFalse(pulled.getJSONObject("backup").has("unlocks"));
    }

    @Test public void aFreshInstallTakesTheBackupAndDoesNotHoldItsOwnAppList() throws Exception {
        State before = armed("com.brave.browser");
        Policy.setHardLock(before, true, 0);
        Policy.addSite(before, "own.example.org");
        JSONObject backup = before.toBackup();

        State fresh = new State();
        assertTrue(fresh.isFresh());
        Sync.applyPush(fresh, new JSONObject().put("backup", backup), 0);
        assertTrue(fresh.armed);
        assertTrue(fresh.settings.hardLock);
        assertNotNull(fresh.hold("com.brave.browser"));
        assertEquals(1, fresh.ownSites.size());

        scan(fresh, list("com.brave.browser", "com.example.bank"), list("com.brave.browser", "com.example.bank"), list());
        assertNull("Bank isn't a new app just because the app was reinstalled", fresh.hold("com.example.bank"));
        assertFalse(fresh.rebaseline);
        scan(fresh, list("com.brave.browser", "com.example.bank", "new.app"), list("new.app"), list());
        assertNotNull("real new apps land held again", fresh.hold("new.app"));
    }

    @Test public void aStaleBackupCantOverwriteAPhoneInUse() throws Exception {
        State s = armed("a.b");
        JSONObject stale = armed("c.d").toBackup();
        Sync.applyPush(s, new JSONObject().put("backup", stale), 0);
        assertNotNull(s.hold("a.b"));
        assertNull(s.hold("c.d"));
    }

    // --- persistence ----------------------------------------------------------------

    @Test public void theFileRoundTrips() throws Exception {
        State s = locked();
        Policy.addSite(s, "own.example.org");
        s.pcSites.add(new State.Site("youtube.com", 30, 5));
        s.hold("a.b").stareSeconds = 90;
        s.known.add("a.b");
        s.released.add("q.r");
        s.unlocks.put("app:a.b", 1234L);
        assertNull(Door.request(s, "a reason", 1000));
        s.clockTrusted = 77;

        State back = State.fromJson(new JSONObject(s.toJson().toString()));
        assertTrue(back.armed);
        assertTrue(back.settings.hardLock);
        assertEquals(Integer.valueOf(90), back.hold("a.b").stareSeconds);
        assertEquals("own.example.org", back.ownSites.get(0).host);
        assertEquals(Integer.valueOf(30), back.pcSites.get(0).stareSeconds);
        assertTrue(back.known.contains("a.b"));
        assertTrue(back.released.contains("q.r"));
        assertEquals(Long.valueOf(1234), back.unlocks.get("app:a.b"));
        assertEquals("a reason", back.request.reason);
        assertEquals(77, back.clockTrusted);
    }

    @Test public void aRequestThatDoesNotAddUpIsNoRequest() throws Exception {
        JSONObject o = new JSONObject();
        o.put("request", new JSONObject().put("requestedAt", 100).put("ripeAt", 50).put("expiresAt", 60));
        assertNull(State.fromJson(o).request);
    }

    @Test public void junkLoadsAsDefaultsNotAsSomethingEasier() throws Exception {
        State s = State.fromJson(new JSONObject("{\"settings\":{\"requiredSeconds\":-5,\"backgroundMode\":\"disco\"},\"holds\":[null,{\"pkg\":\"\"},{\"pkg\":\"a.b\",\"stareSeconds\":-1}],\"ownSites\":[{\"host\":\"not a host\"}]}"));
        assertEquals(5, s.settings.requiredSeconds);
        assertEquals("auto", s.settings.backgroundMode);
        assertEquals(1, s.holds.size());
        assertNull(s.hold("a.b").stareSeconds);
        assertTrue(s.ownSites.isEmpty());
    }

    // --- the Settings guard -----------------------------------------------------------

    @Test public void theGuardGoesByStructureNotWords() {
        assertTrue(Guard.namesSubject("com.android.settings:id/entity_header_title", "The Wall", "The Wall"));
        assertTrue(Guard.namesSubject("com.android.settings:id/admin_name", "The Wall", "The Wall"));
        assertFalse("another app's page", Guard.namesSubject("com.android.settings:id/entity_header_title", "Bank", "The Wall"));
        assertFalse("a row in a list", Guard.namesSubject("android:id/title", "The Wall", "The Wall"));
        assertFalse(Guard.namesSubject(null, "The Wall", "The Wall"));
        assertTrue(Guard.titleIs("The Wall", "The Wall"));
        assertFalse(Guard.titleIs("Accessibility", "The Wall"));
    }

    private static boolean screen(String[]... nodes) {
        Guard.Screen s = new Guard.Screen("The Wall", new java.util.HashSet<>(list("Force stop", "Forcer l'arrêt")));
        for (String[] n : nodes) s.see(n[0], n[1]);
        return s.isAboutTheWall();
    }

    @Test public void composeAppInfoIsTheNameBesideForceStop() {
        assertTrue("seen on Android 14", screen(new String[] {"", "The Wall"}, new String[] {"", "Open"}, new String[] {"", "Force stop"}));
        assertTrue("in French", screen(new String[] {"", "The Wall"}, new String[] {"", "Forcer l'arrêt"}));
        assertFalse("another app's page", screen(new String[] {"", "Bank"}, new String[] {"", "Force stop"}));
        assertFalse("a list that has our row", screen(new String[] {"android:id/title", "The Wall"}, new String[] {"android:id/title", "Display"}));
        assertTrue("the older page, by its header", screen(new String[] {"com.android.settings:id/entity_header_title", "The Wall"}));
    }
}
